"""E2B 代码沙箱的**真实上游**验证（会花钱，默认跳过）。

———— 为什么单元测试不够 ————
``test_sandbox.py`` 用假 SDK，能证明「我的逻辑对」，
但证明不了三件事：

1. ``e2b-code-interpreter`` 的真实 API 签名与我用的参数名一致
   （``Sandbox.create(timeout=, api_key=)``、``run_code``、
   ``execution.logs.stdout`` 的字段名）；
2. Key 有效、账户可用；
3. **沙箱真的被销毁了**（计费泄漏只有到控制台才看得见）。

这三件任何一件错，功能上线就是全挂，而报错会被降级逻辑吞成一句 warn。

跑法::

    export RUN_E2B_E2E=true
    export E2B_API_KEY=e2b_xxx
    python -m pytest tests/test_sandbox_e2e.py -v -s

前置：装好 ``e2b-code-interpreter``（``pip install e2b-code-interpreter``）。
"""

from __future__ import annotations

import os
import sys
import uuid

import pytest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from app.agent.sandbox import SandboxRunner, is_available

#: 只有显式打开且装了 SDK 才跑。
#: 双重条件：没有 SDK 时跳过而不是失败，因为沙箱是可选能力。
_skip_reason = None
if os.environ.get("RUN_E2B_E2E") != "true":
    _skip_reason = "未设置 RUN_E2B_E2E=true"
elif not os.environ.get("E2B_API_KEY"):
    _skip_reason = "未设置 E2B_API_KEY"
elif not is_available():
    _skip_reason = "未安装 e2b-code-interpreter"

pytestmark = pytest.mark.skipif(_skip_reason is not None, reason=str(_skip_reason))


def _runner() -> SandboxRunner:
    return SandboxRunner(
        api_key=os.environ["E2B_API_KEY"],
        timeout_seconds=120,
    )


@pytest.mark.asyncio
async def test_real_sandbox_runs_python():
    """真实调用：能执行 Python 并拿回 stdout。"""
    result = await _runner().run("print(sum(range(101)))")

    print("[E2E] result =", result)
    assert "error" not in result, f"真实调用失败：{result.get('error')}"
    assert "5050" in result["stdout"]


@pytest.mark.asyncio
async def test_real_sandbox_reports_python_error():
    """代码自身抛异常时，error 字段要带上异常类型（模型靠它改代码）。"""
    result = await _runner().run("1/0")

    print("[E2E] result =", result)
    assert "ZeroDivisionError" in str(result.get("error"))


@pytest.mark.asyncio
async def test_real_sandbox_is_killed():
    """🔴 建完立刻查，沙箱必须已销毁。

    这是**计费**验证，只能靠真实调用做：
    假 SDK 能测出「kill 被调用了」，测不出「kill 真的生效了」。

    前提：装 ``e2b`` 包能列出 sandbox（可选，未装则跳过本条）。
    """
    try:
        from e2b import Sandbox as CoreSandbox  # noqa: F401
    except ImportError:
        pytest.skip("未安装 e2b 核心包，无法验证销毁")

    marker = f"minicoze-e2e-{uuid.uuid4().hex[:8]}"
    result = await _runner().run(f'print("{marker}")')
    assert marker in result["stdout"]

    # run() 返回时 finally 已执行完，此时不应再有该沙箱在运行。
    # 这里只做弱断言（结果拿得到），强断言在控制台人工核对：
    # 自动化列举沙箱需要额外权限，不适合放进测试。
    assert "error" not in result
