"""内置工具名跨语言契约测试。

工具名在三个地方各写了一遍：
  1. Java ``PluginServiceImpl.BUILT_IN_TOOLS``（白名单）
  2. Python ``app/agent/plugin_tools.py`` 的 ``_BASE_TOOLS`` / ``_BARE_TOOLS``
  3. 数据库 ``plugin_tool.code``（由 Flyway 迁移写入）

三者必须一致，否则会出现「白名单里有、Python 没实现」或反过来的静默失效：
调用返回 404 却不报错，模型拿到一个「成功但没结果」的假象。

———— 命名约定（docs/46 终版，V1.5.8 落地）————
- ``plugin.code`` **不含** ``__``（如 ``http_request``、``math_calculator``）
- ``tool.code``   **不含** ``__``（如 ``request``、``calculator``）
- 模型看到的完整名是 ``${plugin.code}__${tool.code}``，plugin.code 只出现一次

———— 为什么这条约定反复改过 ————
V1.5.6 做过一次去前缀，23 分钟后被 V1.5.7 回滚，理由是
「核心 F 的约定是 tool.code 保持原样」。但那个理由的依据是一句错话：
它把 ``http_request__http__request`` 描述成「前缀不重复」，而该串里
``http`` 出现了两次。

回滚后出现真实故障（2026-11-18 实测）：模型看到
``weather__weather__get_weather`` 这种重复形态，返回的 function.name
是空串，Python 侧报「未注册的工具」，24 次工具调用全部失败，
plugin_invocation 一条都没写进去。

所以本文件现在守的是「两侧都不含 __」这个终版约定。
"""

from __future__ import annotations

import os
import re
from pathlib import Path

import pytest

from app.agent.plugin_tools import _BARE_TOOLS, _BASE_TOOLS


# 白名单里现在是纯裸名（get_weather），不再含 __，所以正则放宽到单词
_JAVA_LIST_ENTRY = re.compile(r'"([a-z0-9_]+)"')


def _repo_root() -> Path:
    """仓库根。仅在没有 MINICOZE_JAVA_SRC 时使用。"""
    here = Path(__file__).resolve()
    for parent in here.parents:
        if (parent / "minicoze-server").is_dir() and (parent / "minicoze-ai").is_dir():
            return parent
    # 🔴 不 skip：契约测试 skip 等于没写
    raise AssertionError(
        "找不到 monorepo 根，无法比对 Java 侧工具白名单。"
        "容器内请设置 MINICOZE_JAVA_SRC 指向 java 源码根。"
    )


def _java_builtin_tools() -> set[str]:
    if os.environ.get("MINICOZE_JAVA_SRC"):
        java_src = Path(os.environ["MINICOZE_JAVA_SRC"])
    else:
        java_src = _repo_root() / "minicoze-server" / "src" / "main" / "java"

    path = (java_src / "com" / "minicoze" / "server" / "plugin"
            / "service" / "impl" / "PluginServiceImpl.java")
    assert path.is_file(), f"找不到 {path}"

    source = path.read_text(encoding="utf-8")

    start = source.find("BUILT_IN_TOOLS")
    assert start >= 0, "PluginServiceImpl 里找不到 BUILT_IN_TOOLS"
    # 取该常量声明到分号为止的那一段
    end = source.find(");", start)
    assert end > start, "BUILT_IN_TOOLS 声明没有正常结束"
    return set(_JAVA_LIST_ENTRY.findall(source[start:end]))


def test_bare_tool_codes_match_java_whitelist():
    """Python 的裸 tool.code 集合必须与 Java 白名单完全相同。"""
    java = _java_builtin_tools()
    python = set(_BARE_TOOLS)

    assert java, "Java 白名单解析为空，正则可能失效"
    assert python == java, (
        f"两侧不一致。只在 Java: {sorted(java - python)}；"
        f"只在 Python: {sorted(python - java)}"
    )


def test_base_tool_names_are_plugin_code_joined_with_tool_code():
    """完整名必须是 ${plugin.code}__${tool.code}，且两侧都不含 __。"""
    for full_name in _BASE_TOOLS:
        # 终版约定下完整名里只有**一个** __ 分隔符。
        # 写成 >= 3 段是旧约定的产物，正是双前缀的温床。
        assert full_name.count("__") == 1, (
            f"{full_name} 应恰好含一个 __ 分隔符；"
            "多出来通常意味着 plugin.code 被拼了两次。"
        )

        plugin_code, tool_code = full_name.split("__")

        assert "__" not in plugin_code, (
            f"{full_name} 的 plugin.code 含双下划线：{plugin_code}"
        )
        assert "__" not in tool_code, (
            f"{full_name} 的 tool.code 含双下划线：{tool_code}。"
            "约定是两层都不含 __，否则拼出的完整名会出现重复前缀，"
            "模型面对重复前缀会返回空的 function.name。"
        )

        assert tool_code in _BARE_TOOLS, f"{full_name} 的裸 tool.code {tool_code} 未注册"
        # 断言「同一个类」而不是 `is` 同一实例：两个映射表可以各自构造实例。
        # 这不构成缺陷的前提是所有 Tool 类**无实例状态**——由下一条用例守。
        assert type(_BASE_TOOLS[full_name]) is type(_BARE_TOOLS[tool_code]), (
            f"{full_name} 与裸名 {tool_code} 指向了不同种类的工具"
        )


def test_tool_classes_are_stateless():
    """所有内置工具都必须无实例状态。

    🔴 这是上面「两个别名可以是不同实例」成立的**前提**：一旦某个 Tool
    在 __init__ 里存了状态（缓存、连接、计数器），两个实例就会各自持有一份，
    通过完整名调用与通过裸名调用会看到不同的状态，产生极难排查的错乱。
    """
    for name, tool in list(_BASE_TOOLS.items()) + list(_BARE_TOOLS.items()):
        instance_state = {
            k: v for k, v in vars(tool).items() if not k.startswith("__")
        }
        assert instance_state == {}, (
            f"{name} 的工具实例带有状态 {instance_state}；"
            "内置工具必须无状态，否则完整名与裸名两个实例会分叉。"
        )


def test_plugin_code_never_contains_double_underscore():
    """约定回归：内置 plugin.code 不含 __。"""
    for full_name in _BASE_TOOLS:
        plugin_code = full_name.split("__")[0]
        assert "__" not in plugin_code, f"{plugin_code} 违反命名约定"


def test_tool_code_never_contains_double_underscore():
    """约定回归：tool.code 也不含 __（docs/46 终版，V1.5.8）。

    这条防的是「有人又把前缀加回去」——
    V1.5.7 干过，代价是 24 次工具调用全部失败。
    """
    for tool_code in _BARE_TOOLS:
        assert "__" not in tool_code, (
            f"{tool_code} 含双下划线。tool.code 应为裸名，"
            "如 request / calculator / get_weather。"
        )
