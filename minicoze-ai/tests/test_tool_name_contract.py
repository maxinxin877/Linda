"""内置工具名跨语言契约测试。

工具名在三个地方各写了一遍：
  1. Java ``PluginServiceImpl.BUILT_IN_TOOLS``（白名单）
  2. Python ``app/agent/plugin_tools.py`` 的 ``_BASE_TOOLS`` / ``_BARE_TOOLS``
  3. 数据库 ``plugin_tool.code``（由 Flyway 迁移写入）

三者必须一致，否则会出现「白名单里有、Python 没实现」或反过来的静默失效：
调用返回 404 却不报错，模型拿到一个「成功但没结果」的假象。

———— 命名约定（与核心 F / humei 对齐，别再各写一套）————
- ``plugin.code`` **不含** ``__``（如 ``http_request``、``math_calculator``）
- ``tool.code`` **保留** 双下划线（如 ``http__request``、``math__calculator``）
- 模型看到的完整名是 ``${plugin.code}__${tool.code}``

为什么 ``java`` 那份要单独测：它是最容易漂移的一处 —— 只看 Python 和 DB
会漏掉「Java 白名单没同步」，而那条路径会让工具在组装阶段就被过滤掉。
"""

from __future__ import annotations

import os
import re
from pathlib import Path

import pytest

from app.agent.plugin_tools import _BARE_TOOLS, _BASE_TOOLS


_JAVA_LIST_ENTRY = re.compile(r'"([a-z0-9_]+__[a-z0-9_]+)"')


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
    """完整名必须是 ${plugin.code}__${tool.code}，且 plugin.code 不含 __。"""
    for full_name in _BASE_TOOLS:
        parts = full_name.split("__")
        assert len(parts) >= 3, f"{full_name} 不符合 plugin__tool 结构"

        plugin_code = parts[0]
        assert "__" not in plugin_code, (
            f"{full_name} 的 plugin.code 含双下划线：{plugin_code}。"
            "约定是 plugin.code 不含 __，否则无法从完整名反推 tool.code。"
        )

        tool_code = "__".join(parts[1:])
        assert tool_code in _BARE_TOOLS, f"{full_name} 的裸 tool.code {tool_code} 未注册"
        # 断言「同一个类」而不是 `is` 同一实例：_BASE_TOOLS 与 _BARE_TOOLS 是
        # 两次独立构造，两个实例并存。这不构成缺陷的前提是所有 Tool 类
        # **无实例状态**（都没有 __init__、不写 self.xxx）——由下一条用例守。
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
    """约定回归：内置 plugin.code 不含 __（2026-11-12 与核心 F/humei 对齐）。"""
    for full_name in _BASE_TOOLS:
        plugin_code = full_name.split("__")[0]
        assert "__" not in plugin_code, f"{plugin_code} 违反命名约定"


def test_tool_code_keeps_double_underscore():
    """约定回归：tool.code **保留** 双下划线，de-prefix 方案已被否决。

    这条防的是「有人回头又去把 tool.code 的 __ 也去掉」——
    V1.5.6 试过，V1.5.7 已回滚。
    """
    for tool_code in _BARE_TOOLS:
        assert "__" in tool_code, (
            f"{tool_code} 不含双下划线。tool.code 应保留 __，"
            "如 http__request / math__calculator。"
        )
