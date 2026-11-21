"""E2B 代码沙箱：执行模型生成的 Python 代码。

———— 为什么单独成文件 ————
E2B SDK 的生命周期管理（create / kill）与错误处理相当繁琐，
把它关在一个文件里，``tools.py`` 只看到 :meth:`SandboxRunner.run` 这一个入口。
将来换供应商（如换回自建 Docker）只改本文件，调用方一行不动。

———— 四条硬约束 ———
1. **沙箱必须 kill**：E2B 按运行时长计费，漏一次就一直扣钱到超时上限
   （Hobby 账户可达 1 小时）。所以 kill 写在 finally 里，不是防御性编程。
2. **绝不传环境变量进去**：沙箱里跑的是模型写的代码，等同于不可信代码。
   一旦把 AGENT_INTERNAL_TOKEN 带进去，等于把 Java 内部通道交给模型。
3. **输出必须截断**：print 放在循环里能刷出几十 MB，
   直接回灌给模型会让下一轮必然超长失败。
4. **本模块永不抛异常**：失败以 ``{"error": ...}`` 返回。
   这是 tools.py 第一条硬约束（工具失败不中断整轮）的延伸。

———— 为什么延迟导入 boto3 式的 SDK ————
``e2b_code_interpreter`` 不是所有环境都装（容器里没装、单测环境也没装）。
在模块顶层 import 会让整个应用起不来，而沙箱只是**可选能力**。
所以导入放在调用处，配合 :func:`is_available` 做可用性判断。
"""

from __future__ import annotations

import logging
import time
from typing import Any, Dict, Optional

from app.core.config import settings

logger = logging.getLogger("minicoze-ai.agent.sandbox")

__all__ = [
    "SandboxRunner",
    "SANDBOX_TOOL_NAME",
    "SANDBOX_TOOL_DESCRIPTION",
    "SANDBOX_PARAMETERS",
    "MAX_OUTPUT_CHARS",
    "is_available",
]

#: 工具名。
#:
#: 🔴 用 ``run_python`` 而不是 ``code_interpreter``：后者会让模型误以为
#: 「打开一个解释器会话、后续可复用」，而实际每次调用都是全新沙箱。
#: 动词短语对模型判断「什么时候该调」也更友好。
SANDBOX_TOOL_NAME = "run_python"

#: 回灌给模型时 stdout / stderr 各自的字符上限。
#:
#: 与 ``context.py`` 的 MAX_REFERENCE_CHARS（25000）同量级但更小：
#: 代码输出通常是结构化数值或报错栈，不像文档正文那样需要长上下文。
MAX_OUTPUT_CHARS = 8_000

#: 工具描述。
#:
#: 🔴 **必须写明「每次都是全新沙箱」**：这是模型最容易犯错的地方——
#: 它会以为上次定义的变量/装的包还在，于是第二段代码只写「接着上面的」，
#: 结果必然 NameError。参照 _knowledge_description 的教训：描述写不好，
#: 模型就会用错。
SANDBOX_TOOL_DESCRIPTION = (
    "执行一段 Python 代码并返回运行结果。适合需要精确计算、数据处理、"
    "算法验证等场景。\n"
    "使用注意：\n"
    "- 每次调用都是**全新的沙箱**，上一次调用定义的变量、安装的包、"
    "写入的文件都**不会保留**，请把完整的代码放在同一次调用里。\n"
    "- 输出请用 print()，返回值不会自动显示。\n"
    "- 沙箱内没有项目代码和业务数据，也无法访问内网。\n"
    "- 单次执行有硬性时长上限，超时会被终止。"
)

#: 参数 schema。
SANDBOX_PARAMETERS = {
    "type": "object",
    "properties": {
        "code": {
            "type": "string",
            "description": "要执行的完整 Python 代码",
        },
    },
    "required": ["code"],
}


def is_available() -> bool:
    """SDK 是否已安装。

    单独成一个函数是因为 ``tools.py`` 与 ``runtime.py`` 都要判断，
    且**不能靠 ImportError 当控制流**——那会与真实错误混在一起。
    """
    try:
        import e2b_code_interpreter  # noqa: F401
    except ImportError:
        return False
    return True


class SandboxRunner:
    """执行一次 Python 代码。

    刻意**不持有**沙箱实例：一个 Runner 可以服务多次 ``run()``，
    每次调用独立建沙箱、独立销毁。这样并发安全由「不共享可变状态」保证，
    不需要锁，也不会出现「两个工具调用抢同一个沙箱」的问题。
    """

    def __init__(
        self,
        *,
        timeout_seconds: Optional[int] = None,
        api_key: Optional[str] = None,
    ) -> None:
        # 显式参数优先，便于单测注入；不传则回落 settings。
        # 🔴 不在这里读 settings 并缓存成属性——settings 是进程级单例，
        #    但超时值在测试里需要逐用例改，缓存会让测试互相污染。
        self._timeout_seconds = timeout_seconds
        self._api_key = api_key

    def _sandbox_timeout(self) -> int:
        if self._timeout_seconds is not None:
            return self._timeout_seconds
        return int(settings.e2b_timeout_seconds)

    def _resolve_api_key(self) -> str:
        if self._api_key is not None:
            return self._api_key
        return settings.e2b_api_key or ""

    async def run(self, code: str) -> Dict[str, Any]:
        """执行代码，返回 ``{stdout, stderr, error, durationMs}``。

        🔴 本方法**永不抛异常**。任何失败都折成 ``error`` 字段返回，
        由 ``ToolExecutor`` 统一转成 ``tool_result`` 的 FAILED 状态回灌模型。

        返回体刻意与知识库工具同构（都是 dict）：
        ``ToolExecutor.execute`` 靠 ``output.get("error")`` 判失败，
        结构不一致会让失败被记成 SUCCESS（那个坑踩过，见 tools.py:107）。
        """
        started = time.monotonic()

        # 空代码直接挡掉：不浪费一次沙箱创建（创建本身要几百毫秒且计费）
        if not code or not code.strip():
            return self._fail("code 不能为空", started)

        api_key = self._resolve_api_key()
        if not api_key:
            return self._fail("尚未配置 E2B_API_KEY，代码沙箱不可用", started)

        try:
            from e2b_code_interpreter import Sandbox
        except ImportError:
            return self._fail(
                "e2b-code-interpreter 未安装，代码沙箱不可用", started)

        sandbox = None
        try:
            sandbox = await Sandbox.create(
                timeout=self._sandbox_timeout(),
                api_key=api_key,
            )
            execution = await sandbox.run_code(code)
            return self._collect(execution, started)
        except Exception as exc:  # noqa: BLE001 —— 见文件头第 4 条约束
            logger.warning("[sandbox] 代码执行失败 reason=%s", exc)
            return self._fail(str(exc), started)
        finally:
            # 🔴 kill 必须在这里，且自身也要兜住异常：
            #    kill 失败不能覆盖上面已经拿到的执行结果，
            #    更不能让整个工具调用变成未捕获异常。
            if sandbox is not None:
                try:
                    await sandbox.kill()
                except Exception as exc:  # noqa: BLE001
                    # 这里只记日志：沙箱会在 timeout 到期后被云端回收，
                    # 但会多计费一段时间，属于需要人工关注的情况。
                    logger.error(
                        "[sandbox] 沙箱销毁失败（将继续计费直到超时）reason=%s", exc)

    def _collect(self, execution: Any, started: float) -> Dict[str, Any]:
        """把 SDK 的 execution 对象转成回灌结构。

        SDK 的字段名是 ``logs.stdout`` / ``logs.stderr`` / ``error``，
        但不同小版本有过差异，所以全程用 getattr 兜底，
        **绝不让取字段本身变成异常**。
        """
        logs = getattr(execution, "logs", None)
        stdout = _join(getattr(logs, "stdout", None))
        stderr = _join(getattr(logs, "stderr", None))

        result: Dict[str, Any] = {
            "stdout": _truncate(stdout, "stdout"),
            "stderr": _truncate(stderr, "stderr"),
            "durationMs": int((time.monotonic() - started) * 1000),
        }

        error = getattr(execution, "error", None)
        if error is not None:
            # ⚠️ 代码抛异常是**正常现象**（模型写错了），不是工具故障。
            #    仍然折进 error 字段：ToolExecutor 会据此标 FAILED 并回灌，
            #    模型看到报错才能改。只是日志级别用 info，不当异常处理。
            result["error"] = _truncate(str(error), "error")
            logger.info("[sandbox] 代码抛出异常 %s", str(error)[:200])
        return result

    def _fail(self, message: str, started: float) -> Dict[str, Any]:
        """统一的失败返回体。"""
        return {
            "error": message,
            "durationMs": int((time.monotonic() - started) * 1000),
        }


def _join(value: Any) -> str:
    """SDK 的 stdout 可能是 list[str]，也可能已经是 str。"""
    if value is None:
        return ""
    if isinstance(value, str):
        return value
    if isinstance(value, (list, tuple)):
        return "".join(str(item) for item in value)
    return str(value)


def _truncate(text: str, label: str) -> str:
    """超长截断，并告诉模型「后面还有，只是没给你」。

    🔴 **必须带提示**：不说明的话模型以为自己看到了完整输出，
    会基于被截断的数据给出错误结论——这与 context.py 里
    「另有 N 条检索结果未展示」是同一个道理。
    """
    if len(text) <= MAX_OUTPUT_CHARS:
        return text
    head = text[:MAX_OUTPUT_CHARS]
    return (
        f"{head}\n...（{label} 共 {len(text)} 字符，"
        f"已截断，仅显示前 {MAX_OUTPUT_CHARS} 字符）"
    )
