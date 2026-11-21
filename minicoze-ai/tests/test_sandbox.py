"""E2B 代码沙箱的单元测试。

全部用假 SDK（``_install_fake_sdk``），不装 ``e2b-code-interpreter``、
不连网、不建真实沙箱——所以能在容器里跑，也不会产生费用。

———— 为什么每个用例都要写 ————
沙箱的两个典型事故都不是「功能不对」，而是**功能看着能用**：

1. 漏 kill → 沙箱在云端一直跑到超时，持续计费。
   只测成功路径的话，把 finally 改成普通调用，测试照样全绿。
2. 输出不截断 → print 放循环里刷出几十 MB，回灌后下一轮必然超长，
   而这一次调用本身看起来是「成功」的。

所以本文件有两个**防假绿**用例（test_kill_on_success / test_kill_on_error），
以及在 test_truncate_* 里对「必须有截断提示」的对照断言。
"""

from __future__ import annotations

import sys
import types
from typing import Any, List, Optional

import pytest

from app.agent import sandbox as sandbox_mod


# ----------------------------------------------------------------------
# 假 SDK
# ----------------------------------------------------------------------


class _FakeLogs:
    def __init__(self, stdout: Any = None, stderr: Any = None) -> None:
        self.stdout = stdout
        self.stderr = stderr


class _FakeExecution:
    def __init__(self, *, stdout: Any = None, stderr: Any = None,
                 error: Any = None) -> None:
        self.logs = _FakeLogs(stdout, stderr)
        self.error = error


class _FakeSandbox:
    """记录 create/kill 次数，行为可注入。"""

    created: List["_FakeSandbox"] = []
    #: 下一次 run_code 的返回值；None 表示抛异常
    next_execution: Optional[_FakeExecution] = None
    next_exception: Optional[Exception] = None
    #: 让 kill 抛异常
    kill_should_fail: bool = False
    #: create 本身失败
    create_should_fail: bool = False

    def __init__(self) -> None:
        self.killed = False
        self.last_code: Optional[str] = None

    @classmethod
    def reset(cls) -> None:
        cls.created = []
        cls.next_execution = _FakeExecution(stdout="hello\n")
        cls.next_exception = None
        cls.kill_should_fail = False
        cls.create_should_fail = False

    @classmethod
    async def create(cls, **kwargs: Any) -> "_FakeSandbox":
        if cls.create_should_fail:
            raise RuntimeError("sandbox create failed")
        inst = cls()
        inst.create_kwargs = kwargs
        cls.created.append(inst)
        return inst

    async def run_code(self, code: str) -> _FakeExecution:
        self.last_code = code
        if self.next_exception is not None:
            raise self.next_exception
        return self.next_execution  # type: ignore[return-value]

    async def kill(self) -> None:
        self.killed = True
        if self.kill_should_fail:
            raise RuntimeError("kill boom")


def _install_fake_sdk(monkeypatch: pytest.MonkeyPatch) -> None:
    """把假的 e2b_code_interpreter 塞进 sys.modules。

    🔴 必须同时提供 ``SandboxRunner.is_available()`` 依赖的模块名，
    否则「SDK 未安装」的分支会被误触发，所有用例都走不到真实逻辑。
    """
    _FakeSandbox.reset()
    module = types.ModuleType("e2b_code_interpreter")
    module.Sandbox = _FakeSandbox  # type: ignore[attr-defined]
    monkeypatch.setitem(sys.modules, "e2b_code_interpreter", module)


def _runner(**kwargs: Any) -> sandbox_mod.SandboxRunner:
    return sandbox_mod.SandboxRunner(api_key="e2b_test", **kwargs)


# ----------------------------------------------------------------------
# 正常路径
# ----------------------------------------------------------------------


@pytest.mark.asyncio
async def test_run_returns_stdout(monkeypatch):
    _install_fake_sdk(monkeypatch)
    _FakeSandbox.next_execution = _FakeExecution(stdout=["hello\n", "world\n"])

    result = await _runner().run('print("hello")')

    # SDK 的 stdout 可能是 list，必须拼成字符串
    assert result["stdout"] == "hello\nworld\n"
    assert "error" not in result
    assert result["durationMs"] >= 0


@pytest.mark.asyncio
async def test_run_passes_code_through(monkeypatch):
    """传给沙箱的代码必须原样，不能被 strip 掉缩进（Python 靠缩进）。"""
    _install_fake_sdk(monkeypatch)
    code = "if True:\n    print('indented')\n"

    await _runner().run(code)

    assert _FakeSandbox.created[0].last_code == code


# ----------------------------------------------------------------------
# 防假绿：kill 必须被调用
# ----------------------------------------------------------------------


@pytest.mark.asyncio
async def test_kill_called_on_success(monkeypatch):
    """成功路径也要 kill —— 不 kill 就一直计费到超时。"""
    _install_fake_sdk(monkeypatch)

    await _runner().run("print(1)")

    assert _FakeSandbox.created, "沙箱根本没创建"
    assert _FakeSandbox.created[0].killed is True


@pytest.mark.asyncio
async def test_kill_called_on_run_error(monkeypatch):
    """🔴 执行抛异常时 kill 仍必须发生（finally 的意义）。

    这是本文件最重要的一条：把 ``finally`` 改成普通调用后，
    这条会变红，而其他用例全部保持绿。
    """
    _install_fake_sdk(monkeypatch)
    _FakeSandbox.next_exception = RuntimeError("boom")

    result = await _runner().run("raise RuntimeError()")

    assert _FakeSandbox.created[0].killed is True
    assert "boom" in result["error"]


@pytest.mark.asyncio
async def test_kill_failure_does_not_lose_result(monkeypatch):
    """kill 自己失败时，不能覆盖已经拿到的执行结果，也不能抛出去。"""
    _install_fake_sdk(monkeypatch)
    _FakeSandbox.kill_should_fail = True
    _FakeSandbox.next_execution = _FakeExecution(stdout="kept\n")

    result = await _runner().run("print('kept')")

    assert result["stdout"] == "kept\n"
    assert "error" not in result, "kill 失败不该影响本次执行结果"


# ----------------------------------------------------------------------
# 截断
# ----------------------------------------------------------------------


@pytest.mark.asyncio
async def test_truncate_long_stdout(monkeypatch):
    _install_fake_sdk(monkeypatch)
    huge = "x" * (sandbox_mod.MAX_OUTPUT_CHARS + 5_000)
    _FakeSandbox.next_execution = _FakeExecution(stdout=huge)

    result = await _runner().run("print('x' * 99999)")

    out = result["stdout"]
    assert len(out) < len(huge)
    # 🔴 对照断言：必须告诉模型「被截断了」。
    #    只断言 len 变小的话，把截断改成丢尾部、不给提示，测试照样绿。
    assert "已截断" in out


@pytest.mark.asyncio
async def test_short_stdout_not_truncated(monkeypatch):
    """对照用例：短输出不能被加上截断提示，否则模型会以为结果不完整。"""
    _install_fake_sdk(monkeypatch)
    _FakeSandbox.next_execution = _FakeExecution(stdout="short\n")

    result = await _runner().run("print('short')")

    assert result["stdout"] == "short\n"
    assert "已截断" not in result["stdout"]


# ----------------------------------------------------------------------
# 失败路径：一律返回 error，不抛
# ----------------------------------------------------------------------


@pytest.mark.asyncio
async def test_empty_code_does_not_create_sandbox(monkeypatch):
    """空代码直接挡掉：创建沙箱要几百毫秒且计费。"""
    _install_fake_sdk(monkeypatch)

    result = await _runner().run("   \n  ")

    assert result["error"]
    assert _FakeSandbox.created == [], "空代码不该创建沙箱"


@pytest.mark.asyncio
async def test_missing_api_key_returns_error(monkeypatch):
    _install_fake_sdk(monkeypatch)
    runner = sandbox_mod.SandboxRunner(api_key="")

    result = await runner.run("print(1)")

    assert "E2B_API_KEY" in result["error"]
    assert _FakeSandbox.created == [], "没有 Key 不该创建沙箱"


@pytest.mark.asyncio
async def test_create_failure_returns_error(monkeypatch):
    _install_fake_sdk(monkeypatch)
    _FakeSandbox.create_should_fail = True

    result = await _runner().run("print(1)")

    assert "sandbox create failed" in result["error"]


@pytest.mark.asyncio
async def test_missing_sdk_returns_error(monkeypatch):
    """SDK 没装时返回 error，不是 ImportError 崩掉整轮对话。"""
    monkeypatch.setitem(sys.modules, "e2b_code_interpreter", None)
    runner = sandbox_mod.SandboxRunner(api_key="e2b_test")

    result = await runner.run("print(1)")

    assert "未安装" in result["error"]


@pytest.mark.asyncio
async def test_user_code_exception_reported_as_error(monkeypatch):
    """模型写错代码（ZeroDivisionError）要折进 error，让模型看到才能改。"""
    _install_fake_sdk(monkeypatch)
    _FakeSandbox.next_execution = _FakeExecution(
        stdout="", stderr="ZeroDivisionError", error="ZeroDivisionError: division by zero")

    result = await _runner().run("print(1/0)")

    assert "ZeroDivisionError" in result["error"]


# ----------------------------------------------------------------------
# 可用性
# ----------------------------------------------------------------------


def test_is_available_false_when_sdk_missing(monkeypatch):
    monkeypatch.setitem(sys.modules, "e2b_code_interpreter", None)
    assert sandbox_mod.is_available() is False


def test_is_available_true_when_sdk_present(monkeypatch):
    _install_fake_sdk(monkeypatch)
    assert sandbox_mod.is_available() is True


def test_tool_description_warns_about_fresh_sandbox():
    """描述里必须有「每次都是全新沙箱」。

    模型的典型错误是第二段代码只写「接着上面的」，
    少了这句它会反复写错，而用户看到的是「Agent 很笨」。
    """
    assert "全新" in sandbox_mod.SANDBOX_TOOL_DESCRIPTION
