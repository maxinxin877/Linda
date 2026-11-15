"""错误码跨语言契约测试。

背景：错误码有两份定义 —— Java ``com.minicoze.server.common.ErrorCode``
和 Python ``app.errors.ErrorCode``。Python 发出的 error 事件会被 Java 原样
转发给前端，所以同一个语义必须在两边是同一个数字。

真实踩过的坑：``PARAM_INVALID`` 在 Python 是 40001、Java 是 40000，
而 Python 侧注释明写「与 Java 侧保持一致」。注释管不住漂移，
这个测试直接读两边源码逐条比对。

设计取舍：读源码而不是通过 HTTP 对齐 —— 后者要起两个服务，跑得慢且脆弱；
错误码是**静态常量**，源码级比对足够，且能在 CI 里秒级失败。
"""

from __future__ import annotations

import os
import re
from pathlib import Path

import pytest

from app.errors import ErrorCode


# Java ErrorCode 枚举项形如：  PARAM_INVALID(40000, "参数校验失败", 200),
_JAVA_ENTRY = re.compile(r"^\s*([A-Z][A-Z0-9_]*)\s*\(\s*(-?\d+)\s*,", re.MULTILINE)


def _java_error_code_file() -> Path:
    """定位 Java 侧 ErrorCode.java。

    查找顺序：
      1. 环境变量 ``MINICOZE_JAVA_SRC``（容器内跑测试时指向已复制的源码）
      2. 从本文件向上找仓库根（含 minicoze-web / minicoze-server 三个目录）

    🔴 **找不到就 fail，绝不 skip**：契约测试的价值全在「真的比对了」。
    此前写成 ``pytest.skip``，在容器里跑时 7 个用例全部静默跳过，
    输出仍是「全绿」——这正是本测试要防的假绿，自己先犯了。
    """
    override = os.environ.get("MINICOZE_JAVA_SRC")
    if override:
        candidate = Path(override) / "com" / "minicoze" / "server" / "common" / "ErrorCode.java"
        assert candidate.is_file(), (
            f"MINICOZE_JAVA_SRC={override} 下找不到 ErrorCode.java")
        return candidate

    here = Path(__file__).resolve()
    for parent in here.parents:
        candidate = (
            parent / "minicoze-server" / "src" / "main" / "java"
            / "com" / "minicoze" / "server" / "common" / "ErrorCode.java"
        )
        if candidate.is_file():
            return candidate

    raise AssertionError(
        "找不到 Java 侧 ErrorCode.java，无法做跨语言契约比对。\n"
        "  在 monorepo 里跑：把测试放在 minicoze-ai/ 下即可。\n"
        "  在容器里跑：设置 MINICOZE_JAVA_SRC 指向 java 源码根目录。\n"
        "  故意 skip 会让契约测试变成摆设 —— 所以这里直接失败。"
    )


def _parse_java_codes() -> dict[str, int]:
    source = _java_error_code_file().read_text(encoding="utf-8")
    return {name: int(code) for name, code in _JAVA_ENTRY.findall(source)}


def _python_codes() -> dict[str, int]:
    """取 Python ErrorCode 的类属性（只取 int 常量，不取方法）。"""
    return {
        name: value
        for name, value in vars(ErrorCode).items()
        if name.isupper() and isinstance(value, int)
    }


def test_java_codes_were_actually_parsed():
    """前置保护：解析失败会让下面的比对变成空对空、假绿。"""
    java = _parse_java_codes()

    assert len(java) > 20, f"只解析出 {len(java)} 个 Java 错误码，正则可能失效: {java}"
    assert java["PARAM_INVALID"] == 40000
    assert java["AGENT_TIMEOUT"] == 50401


def test_python_codes_were_actually_parsed():
    python = _python_codes()

    assert len(python) >= 5, f"只解析出 {len(python)} 个 Python 错误码: {python}"


@pytest.mark.parametrize("name", sorted(_python_codes()))
def test_python_code_matches_java(name: str):
    """Python 会发出的每一个码，都必须在 Java 里是同一个数字。"""
    java = _parse_java_codes()
    python = _python_codes()

    assert name in java, f"Python 发出了 {name}，但 Java ErrorCode 里没有这个枚举"
    assert python[name] == java[name], (
        f"{name} 两边不一致：Python={python[name]}，Java={java[name]}。"
        f"Python 发出的码会被 Java 原样转发给前端，不一致会让前端走到错误分支。"
    )


def test_param_invalid_is_40000_not_40001():
    """历史缺陷回归：PARAM_INVALID 曾是 40001，与 Java 的 40000 不符。

    单独列一条不带参数化的用例，是为了让这条历史信息留在测试名里，
    而不是淹没在参数化列表里。
    """
    assert ErrorCode.PARAM_INVALID == 40000
    assert _parse_java_codes()["PARAM_INVALID"] == 40000
