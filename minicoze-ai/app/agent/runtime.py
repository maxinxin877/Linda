"""ReAct 运行时：模型循环 + 工具调度。

这是**核心编排的主体**。Java 侧只做「业务数据 + 鉴权 + 落库」，
「模型怎么调、调哪些工具、工具结果怎么回灌」全在这里。

———— 循环长什么样 ————
```
  ┌─→ 调模型（流式）→ 吐 token ─┐
  │        │                    │
  │        ↓ 要调工具？          │
  │   ┌────┴────┐  否 → 发 done，结束
  │   是         │
  │   ↓         │
  │ 执行工具 → 发 tool_call / tool_result / reference
  │   ↓
  │ 把「助手请求调用」+「工具结果」回灌进 messages
  └───┘（下一轮）
```

———— 三条硬约束 ————
1. 🔴 **工具调用轮数有上限**（``toolCallLimit``，默认 3）。
   模型可能反复调同一个工具直到超 token，无上限会把服务打满。
   触顶时**降级为「禁用工具再问一次」**，让模型用已有信息直接作答 ——
   不是直接报错，用户仍能拿到答案。
2. 🔴 **工具执行失败不中断整轮对话**：失败信息作为 tool_result 回灌给模型，
   让模型自己决定是换参数重试还是直接回答。
3. 🔴 **reference 事件在 tool_result 之后发**：检索工具的结果同时产生
   tool_result 与若干 reference，前端靠这个顺序把引用挂在正确的工具下。
"""

from __future__ import annotations

import asyncio
import json
import logging
import time
from typing import Any, AsyncIterator, Dict, List, Optional, Tuple

from app.agent.context import prepare_chunks
from app.agent.events import RuntimeEvent as RuntimeEventBase
from app.agent.sandbox import (
    SANDBOX_PARAMETERS,
    SANDBOX_TOOL_DESCRIPTION,
    SANDBOX_TOOL_NAME,
    is_available as sandbox_is_available,
)
from app.agent.messages import (
    assistant_tool_call_message,
    merge_tool_calls,
    tool_result_message,
)
from app.agent.schema import (
    AgentConfig,
    AgentRunRequest,
    AgentTool,
    SseEventType,
)
from app.agent.text_guard import ToolCallMarkupFilter
from app.agent.tools import KNOWLEDGE_TOOL_NAME, VISION_TOOL_NAME, ToolExecutor
from app.client.llm import LlmClient, ToolCallDelta
from app.core.config import settings
from app.core.trace import current_trace_id
from app.core.turn import reset_user_message_id, set_user_message_id
from app.errors import AgentError, ErrorCode
from app.knowledge import service as knowledge_service

logger = logging.getLogger("minicoze-ai.agent.runtime")

__all__ = ["AgentRuntime", "RuntimeEvent", "KNOWLEDGE_TOOL_NAME"]

#: 知识库检索工具名。🔴 这是 Python 侧的**内置**工具（检索实现是回调核心 B），
#: 不由 Java 传入 —— Java 传入的 tools 只有插件与工作流两类。
KNOWLEDGE_TOOL_NAME = "knowledge_search"

#: 思考与正文共用一个 max_tokens 预算时，给正文留的最小额度。
#:
#: 推理模型（deepseek-flash 等）会先输出 reasoning_content 再输出 content，
#: 两者**共用同一个 max_tokens**。实测 Agent 把 max_tokens 配成 1024 时，
#: 长推理会把预算整段吃光，finish_reason 变成 length 而正文一个 token 都没有，
#: 用户侧表现为「页面一片空白且没有任何报错」，5 次复现里 ttft 全等于 duration。
#:
#: 这里不是替用户改配置，而是拒绝一个必然产出空回答的组合：
#: 预算低于此值时抬到该值，并打 WARNING 让配置方知道。
MIN_OUTPUT_BUDGET = 512

#: 降级轮（工具轮数触顶后强制写正文）的正文最小预算。
#:
#: 🔴 为什么不能沿用配置的 max_tokens：
#: 普通轮里模型可能把预算花在工具调用上（思考 + tool_calls 分片），
#: 实际用于正文的很少；但降级轮要**一次性把完整回答写完**，
#: 两者性质完全不同，共用一个额度必然导致「写了半截就断」。
#:
#: 实测（2026-11-12，trace f7cd356f...）：某 Agent 配 max_tokens=1024，
#: 3 轮工具后进入降级轮，正文写到 1102 字符就断了 —— 用户看到的是
#: 「第二点刚写一个条目就没了」，且没有任何提示。
#:
#: 取 4096：约合 2700 中文字，足够一份结构化综述；同时不至于失控。
#: 只抬不降 —— 配置本来更大的（如 8192）不受影响。
DEGRADED_MIN_OUTPUT_BUDGET = 4096


# RuntimeEvent 的实现在 app/agent/events.py。这里只做**别名导出**，
# 不重新定义（含不继承）：否则 isinstance 判定与类型相等性都会分叉。
RuntimeEvent = RuntimeEventBase


class AgentRuntime:
    """一次 Agent 执行的运行时。**每个请求 new 一个**，内部不持有跨请求状态。"""

    def __init__(self, request: AgentRunRequest) -> None:
        self.request = request
        self.context = request.context
        self.config: AgentConfig = self.context.agent_config or AgentConfig()
        self.tool_call_limit = request.tool_call_limit_or_default()
        self.timeout_seconds = request.timeout_seconds_or_default()

        # 🔴 模型连接信息**按 Agent 动态取**（base_url / api_key / model_name / protocol），
        #    来自核心 E 装配的 agent_config —— 不同 Agent 可挂不同服务商，
        #    用固定配置项就锁死成一家了。
        #    protocol 决定端点路径、鉴权头与流式帧解析，必须一起传下去。
        self.llm = LlmClient(
            base_url=self.config.base_url,
            api_key=self.config.api_key,
            protocol=self.config.protocol,
        )
        # 推理模型把思考也算进 max_tokens，配置过小的预算会被思考整段吃光，
        # 正文一个 token 都不剩（实测 1024 时 5 次里 ttft 全等于 duration）。
        # 这里挡住这种必然产出空回答的组合，而不是替用户静默改配置——
        # 抬升要给日志，让配置方能发现 Agent 的 max_tokens 设小了。
        self._effective_max_tokens = self._guard_max_tokens()
        # 本轮统计，done 事件要用
        self._llm_call_count = 0
        self._tool_call_count = 0
        # 工具失败次数：与 toolCallCount 分开统计，
        # 否则「调用了 3 次、失败了 3 次」和「调用了 3 次、全成功」在链路上长得一模一样
        self._tool_failed_count = 0
        self._reference_count = 0
        self._prompt_tokens = 0
        self._completion_tokens = 0
        self._total_tokens = 0
        # 🔴 推理模型的思考过程 token 数（DeepSeek 的 reasoning_tokens）
        self._reasoning_tokens = 0
        self._started_at = time.monotonic()
        #: 首个**正文** token 的时间。语义是「答案开始输出」。
        self._ttft_ms: Optional[int] = None
        #: 首个**任意** token（含思维链）的时间。语义是「用户看到画面在动」。
        #:
        #: 🔴 为什么必须与 _ttft_ms 分开记（2026-11-18 定案，见 docs/74 第三章）：
        #:    思维链也是推给前端的（reasoning=true 的 token 帧），用户屏幕上真的在动。
        #:    只记正文首字，等于把「思考久但响应快」的模型误判成慢。
        #:    对这一项而言，思维链和正文没有区别——都是「屏幕上有反应」。
        self._first_reasoning_ms: Optional[int] = None
        # 降级轮空正文的补偿只做一次，避免模型持续吐标记导致死循环
        self._degraded_compensated = False

    # ---------------- 对外入口 ----------------

    def _guard_max_tokens(self) -> Optional[int]:
        """给正文留一个不可压缩的最小预算。

        推理模型的 reasoning_content 与 content 共用 max_tokens。配置小于
        MIN_OUTPUT_BUDGET 时，长推理会把预算吃光，finish_reason 变成 length，
        正文为空——用户只看到空白页面，且系统仍记 SUCCEEDED。

        只抬不降：配置本来就够大的不受影响；未配置（None）也返回 None，
        继续沿用上游默认值，不擅自改变既有行为。
        """
        configured = self.config.max_tokens
        if configured is None or configured >= MIN_OUTPUT_BUDGET:
            return configured
        logger.warning(
            "[runtime] max_tokens=%s 小于最小预算 %s，推理模型的思考会吃光预算"
            "导致正文为空；本次按 %s 调用 traceId=%s",
            configured, MIN_OUTPUT_BUDGET, MIN_OUTPUT_BUDGET,
            getattr(self.context, "trace_id", None),
        )
        return MIN_OUTPUT_BUDGET

    async def run(self) -> AsyncIterator[RuntimeEvent]:
        """执行一轮对话，产出事件流。

        ⚠️ **本方法不抛异常**（除参数级错误）：任何运行期异常都翻译成
        ``error`` 事件 yield 出去。理由：Java 侧靠 ``error`` 事件收尾落库，
        若 Python 直接抛异常断开连接，Java 只能看到「流中断」，
        拿不到错误码与错误信息。
        """
        try:
            # 绑本轮 user 消息 id：视觉工具要按它反查图片，而 args 是模型可控的，
            # 不能让模型自己指定 messageId。必须包住整个生成器 ——
            # 工具执行发生在 yield 之后的下一轮模型调用之前，那时仍在同一上下文里。
            message_token = set_user_message_id(self.context.user_message_id)
            try:
                async for event in self._run():
                    yield event
            finally:
                reset_user_message_id(message_token)
        except Exception as exc:  # noqa: BLE001 —— 统一翻译成 error 事件
            logger.exception("[runtime] 执行异常 traceId=%s", current_trace_id() or "-")
            if isinstance(exc, AgentError):
                yield RuntimeEvent(SseEventType.ERROR, exc.to_payload())
            else:
                yield RuntimeEvent(SseEventType.ERROR, {
                    "code": ErrorCode.INTERNAL_ERROR,
                    "message": f"Agent 执行异常: {exc}",
                })

    async def _run(self) -> AsyncIterator[RuntimeEvent]:
        messages = self._build_messages()
        tools = self._build_tool_definitions()
        tool_specs = self._tool_specs()

        # ---- 预检索（可选，由 extra.prefetchKnowledge 开关） ----
        # 为什么值得单独做：让模型「先决定调检索 → 拿到结果 → 再决定要不要调第二次
        # → 最后才答」的代价是每一轮一次完整的模型往返，实测每轮 1.2-2.0s。
        # 用户输入的检索词在一开始就是确定的，提前检索能把 1-2 轮往返直接省掉。
        # 默认关闭：对「你好」这类寒暄白跑一次检索是浪费，且会改变回答口吻。
        if self._prefetch_enabled():
            chunks, references = await self._prefetch_knowledge()
            if chunks:
                messages.insert(
                    1,
                    {
                        "role": "system",
                        "content": self._render_prefetched_context(chunks),
                    },
                )
            # 引用事件先发出去：前端靠它把「引用」卡片挂在答案上方，
            # 晚发会出现在答案之后，看起来像是答案的补充说明。
            for reference in references:
                yield RuntimeEvent(SseEventType.REFERENCE, reference)

        round_index = 0
        while True:
            round_index += 1
            # 🔴 触顶降级：这一轮**禁用工具**，逼模型用已有信息直接作答
            allow_tools = tools if round_index <= self.tool_call_limit else []
            degraded = round_index > self.tool_call_limit

            # 🔴 降级轮要一次写完整个回答，不能沿用普通轮的额度。
            #
            # 普通轮里模型可能把预算花在工具调用上，实际用于正文的很少；
            # 而降级轮必须把完整答案写出来 —— 共用额度就会「写半截就断」。
            # 实测：max_tokens=1024 的 Agent，降级轮正文写到 1102 字符就没了，
            # 用户看到的是「第二点刚起头就断」，且前端没有任何提示。
            #
            # 只抬不降：配置本来就够大（如 8192）的不受影响。
            effective_max_tokens = self._effective_max_tokens
            if degraded and effective_max_tokens is not None:
                effective_max_tokens = max(effective_max_tokens, DEGRADED_MIN_OUTPUT_BUDGET)

            assistant_text_parts: List[str] = []
            tool_calls: List[ToolCallDelta] = []
            finish_reason: Optional[str] = None

            # 🔴 llmCallCount 在**进入循环时**加一，不是在收到每个 delta 时加。
            #    delta 是流式分片，一次调用会产生几十个——按 delta 计数会让
            #    「LLM 调用轮数」变成「分片数」，落库后完全对不上真实成本。
            self._llm_call_count += 1

            # 本轮正文的伪工具调用标记过滤（见 app/agent/text_guard.py）：
            # 模型在拿不到 tools 时会把调用意图当普通文本吐出来，不能让它进正文。
            text_guard = ToolCallMarkupFilter()

            async for delta in self.llm.stream_chat(
                messages=messages,
                model=self.config.model_name or None,
                tools=allow_tools or None,
                temperature=self.config.temperature,
                top_p=self.config.top_p,
                max_tokens=effective_max_tokens,
            ):
                if delta.content:
                    # 正文首字：代表「答案开始输出」
                    if self._ttft_ms is None:
                        self._ttft_ms = int((time.monotonic() - self._started_at) * 1000)
                    # 正文当然也是「屏幕上有反应」，两个指标一起记
                    if self._first_reasoning_ms is None:
                        self._first_reasoning_ms = self._ttft_ms
                    visible = text_guard.feed(delta.content)
                    if visible:
                        assistant_text_parts.append(visible)
                        yield RuntimeEvent(SseEventType.TOKEN, {"text": visible})
                elif delta.reasoning:
                    # 🔴 推理模型的思考过程。
                    #    走同一个 token 事件但带 reasoning=true 标记——
                    #    7 类事件是冻结契约，不能为思维链新增第 8 类。
                    #    Java 侧见到这个标记**不累加进 message.content**
                    #    （思维链不是正文），只推给前端显示。
                    #    不推的话，用户面对的是「长时间空白 → 突然蹦出答案」。
                    #
                    # 🔴 思维链是用户看到的第一样东西，必须计入首响应时间。
                    #    只记正文首字的话，思考 10s 才出答案的模型
                    #    与真的卡了 10s 的模型，指标上完全一样——这是两种体验。
                    if self._first_reasoning_ms is None:
                        self._first_reasoning_ms = int(
                            (time.monotonic() - self._started_at) * 1000)
                    yield RuntimeEvent(SseEventType.TOKEN, {
                        "text": delta.reasoning,
                        "reasoning": True,
                    })
                if delta.tool_calls:
                    tool_calls = self._merge_tool_calls(tool_calls, delta.tool_calls)
                if delta.finish_reason:
                    finish_reason = delta.finish_reason
                self._accumulate_usage(delta.usage)

            # 流末尾把过滤器压着的尾巴放出来；被丢弃的块只记日志，不进正文
            tail = text_guard.flush()
            if tail:
                assistant_text_parts.append(tail)
                yield RuntimeEvent(SseEventType.TOKEN, {"text": tail})
            if text_guard.suppressed:
                logger.warning("[runtime] 模型正文里出现原始工具调用标记，已丢弃"
                               "（tools 未下发或轮数触顶）traceId=%s",
                               self.context.trace_id)

            assistant_text = "".join(assistant_text_parts)

            # 触顶降级轮拿到空正文时，补一次「用已有信息作答」的机会。
            #
            # 这个分支解决的是 text_guard 过滤后的真空：模型被禁用工具后常把
            # 「我还想查一下」当成标记吐出来，标记被整块丢掉后正文就是空的 ——
            # 用户看到一个没有任何内容的空气泡。实测该形态在 tool_limit 轮稳定出现。
            #
            # 只补一次（_compensated 标志），否则模型持续吐标记会变成死循环。
            # 补偿轮依旧不带 tools，否则等于绕过轮数上限。
            if (degraded and not assistant_text.strip()
                    and not self._degraded_compensated):
                self._degraded_compensated = True
                logger.warning("[runtime] 降级轮正文为空（疑为标记被过滤），"
                               "将补一次强制作答 traceId=%s", self.context.trace_id)
                messages.append({
                    "role": "user",
                    "content": "已到工具调用上限。请直接基于目前已知的信息给出回答，"
                               "不要再调用任何工具，也不要输出任何调用标记。",
                })
                # 回到循环顶部：round_index 继续自增，仍然满足 > tool_call_limit，
                # 所以下一次调用的 allow_tools 依旧是 []，不会误开工具。
                continue

            # 🔴 触顶后的那一轮**不再执行工具**，直接收尾。
            #    这一轮请求里没带 tools，正常模型不会返回 tool_calls；但若它偏偏
            #    返回了（模型异常 / 上游 mock / 被注入的指令），继续执行就等于
            #    「工具轮数上限失效」——无限循环，服务被打满。
            if degraded or not tool_calls:
                # 🔴 降级必然要反映进 finishReason，不能只在「模型还想调工具」时才标。
                #
                #    此前只有 degraded and tool_calls 分支写 tool_limit；若模型在触顶那轮
                #    自己就收手了（很常见：被禁用工具后直接作答），会落到 else 里取
                #    "stop" —— 本轮实际是被我们限制掉的，链路页却显示「正常结束」，
                #    与真正一轮说完完全看不出区别。degraded 只在 done 帧临时可见，
                #    Java 侧 AgentRunSummary 并不落库它，所以这个信息全靠 finishReason 承载。
                if degraded:
                    logger.info("[runtime] 工具轮数触顶(%d)，已降级为直接回答 traceId=%s "
                                "模型仍请求工具=%s",
                                self.tool_call_limit, self.context.trace_id, bool(tool_calls))
                    if tool_calls:
                        logger.warning("[runtime] 工具轮数触顶(%d)后模型仍请求工具，"
                                       "已忽略并直接收尾", self.tool_call_limit)
                    # 沿用模型的 "tool_calls" 会让前端以为「工具调用中断」；
                    # 用 "tool_limit" 明示「因工具轮数触顶而结束」。
                    effective_reason = "tool_limit"
                else:
                    effective_reason = finish_reason or "stop"

                # 推理模型的思考过程与正文共用 max_tokens 预算。长思考会把预算
                # 吃干净，finish_reason 变成 length 而正文一个 token 都没输出，
                # 用户侧表现为「页面一片空白、也没有任何报错」。
                # 这里必须显式标记出来，否则前端只能靠「内容为空」去猜。
                truncated = effective_reason == "length"
                empty_body = not assistant_text.strip()
                if truncated:
                    logger.warning(
                        "[runtime] 模型输出被 max_tokens 截断 traceId=%s "
                        "completionTokens=%s reasoningTokens=%s 正文为空=%s",
                        self.context.trace_id, self._completion_tokens,
                        self._reasoning_tokens, empty_body)

                yield RuntimeEvent(SseEventType.DONE, self._build_done_payload(
                    finish_reason=effective_reason,
                    degraded=degraded,
                    truncated=truncated,
                    empty_body=empty_body,
                ))
                return

            # 有工具调用 → 回灌助手消息 + 执行工具
            messages.append(self._assistant_tool_call_message(tool_calls, assistant_text))
            executor = self._tool_executor()

            # 🔴 并发**执行**、串行**发事件**。
            #
            # 模型可以在同一轮返回多个 tool_calls（实测出现过一次 6 个，
            # 串行跑掉 12.8 秒）。并行执行能把工具耗时从「累加」变成「取最大」。
            #
            # 但事件必须按 tool_calls 的原始顺序发：
            #   - 前端按 tool_result 之后紧跟 reference 来挂载引用卡片
            #   - 异步生成器本身也不能并发 yield
            # 所以先并发跑完、各自收集事件，再按序吐出。
            #
            # 并发受 settings.tool_max_concurrency 限制：一次性打下游没好处，
            # 真正的瓶颈是 Java 之后的外部 HTTP 服务。
            per_call_events = await self._run_tools_with_limit(executor, tool_calls, tool_specs)

            for call, events in zip(tool_calls, per_call_events):
                output = None
                for event in events:
                    if event.type == SseEventType.TOOL_RESULT:
                        output = event.data.get("output")
                        # 计数从事件载荷里读，不依赖实例属性（并行下会互相覆盖）
                        self._tool_call_count += 1
                        if event.data.get("status") == "FAILED":
                            self._tool_failed_count += 1
                    elif event.type == SseEventType.REFERENCE:
                        self._reference_count += 1
                    yield event
                # 工具结果回灌，让模型基于结果继续。
                # 🔴 失败时 output 为 None —— 回灌一条明确的失败说明，
                #    模型才知道「工具没跑成」而不是「工具返回了空」。
                messages.append(self._tool_result_message(call, output))

    async def _run_tools_with_limit(self, executor: "ToolExecutor",
                                    tool_calls: List[ToolCallDelta],
                                    tool_specs: Dict[str, AgentTool]) -> List[List[RuntimeEvent]]:
        """并发执行本轮的多个工具调用，受并发上限与单工具超时约束。

        返回顺序与 ``tool_calls`` 严格一致（``gather`` 保证结果顺序与入参顺序相同），
        调用方据此串行发事件，保住前端「tool_result 紧跟 reference」的假设。

        🔴 单个工具超时只把**它自己**标记为失败，不影响同批其它工具。
        工具失败本就不该中断整轮对话（既有硬约束），超时是失败的一种。
        """
        semaphore = asyncio.Semaphore(max(1, settings.tool_max_concurrency))

        async def run_one(call: ToolCallDelta, call_id: str) -> List[RuntimeEvent]:
            async with semaphore:
                try:
                    return await asyncio.wait_for(
                        self._collect_tool_events(executor, call, tool_specs, call_id),
                        timeout=settings.tool_timeout_seconds,
                    )
                except asyncio.TimeoutError:
                    # 超时：产出与「执行失败」同构的事件，让调用方与前端
                    # 走同一条失败路径，不必为超时特判
                    logger.warning(
                        "[runtime] 工具执行超时(%ss) toolName=%s callId=%s traceId=%s",
                        settings.tool_timeout_seconds, call.name, call_id,
                        current_trace_id() or "-")
                    return [
                        RuntimeEvent(SseEventType.TOOL_CALL, {
                            "toolCallId": call_id,
                            "toolName": call.name or "",
                            "arguments": call.parsed_arguments(),
                        }),
                        RuntimeEvent(SseEventType.TOOL_RESULT, {
                            "toolCallId": call_id,
                            "toolName": call.name or "",
                            "status": "FAILED",
                            "output": None,
                            "error": f"工具执行超时（超过 {settings.tool_timeout_seconds}s）",
                            "durationMs": int(settings.tool_timeout_seconds * 1000),
                        }),
                    ]

        return await asyncio.gather(*[
            run_one(call, call.id or f"call_{call.index}")
            for call in tool_calls
        ])

    async def _collect_tool_events(self, executor: "ToolExecutor", call: ToolCallDelta,
                                   tool_specs: Dict[str, AgentTool],
                                   call_id: str) -> List[RuntimeEvent]:
        """执行一次工具调用，把产出的事件收集成列表。

        抽成独立方法是因为：``execute()`` 是异步生成器，不能直接丢进
        ``asyncio.gather``（gather 要的是协程，不是生成器）。

        单个调用内部的异常已被 ``execute()`` 兜住（转成 FAILED 事件），
        这里不需要再 try —— 但真若漏网也会被 gather 传播出来，
        由外层 catch 处理，不会静默吞掉。
        """
        return [event async for event in executor.execute(call, tool_specs, call_id)]

    # ---------------- 上下文组装 ----------------

    def _build_messages(self) -> List[Dict[str, Any]]:
        """组装发给大模型的消息列表（OpenAI 格式）。

        顺序：system → 历史 → 本轮输入（历史已在 context.messages 中按时间正序）。
        """
        messages: List[Dict[str, Any]] = []

        system_prompt = self._render_variables(self.config.system_prompt or "")
        # 视觉工具在工具列表里 = 本轮确实带了图片。补一句提示，否则模型
        # 很可能完全忽略图片直接作答 —— 这是「工具化」相比「预转述」唯一的
        # 体验风险：预转述时描述已经在正文里，模型不可能没看见。
        if self._has_vision_tool():
            system_prompt = (system_prompt + "\n\n"
                             "本轮用户上传了图片。若回答需要依据图片内容"
                             "（图中文字、数字、表格、界面细节等），"
                             "必须先调用 vision__describe_image 并给出具体问题，"
                             "不要凭猜测回答图片里的内容。").strip()
        if system_prompt.strip():
            messages.append({"role": "system", "content": system_prompt})

        for msg in self.context.messages:
            content = self._render_variables(msg.content or "")
            if not content and msg.role != "ASSISTANT":
                # 空消息发给模型没意义，反而浪费 token；但 assistant 的空回复要保留
                continue
            entry: Dict[str, Any] = {"role": self._normalize_role(msg.role), "content": content}
            if msg.name:
                entry["name"] = msg.name
            messages.append(entry)

        # 🔴 上下文内容与顺序的排障日志：多轮对话记不住用户问过什么时，
        #    第一眼要看的就是这里——历史 USER 消息在不在、顺序对不对。
        logger.info("[agent] 上下文 %d 条: %s", len(messages),
                    " | ".join(f"{m['role']}:{m['content'][:30]}" for m in messages))

        return messages

    def _render_variables(self, text: str) -> str:
        """把 ``{{变量名}}`` 替换为 variables 里的值。

        🔴 **未命中的占位符原样保留**：替换成空串会让 prompt 出现空洞，
        模型可能把 ``{{current_time}}`` 当成字面量理解。保留原样至少能让开发者
        从模型输出里看出「变量没注入」。
        """
        if not text or "{{" not in text:
            return text
        variables = self.context.variables or {}
        for key, value in variables.items():
            text = text.replace("{{" + str(key) + "}}", str(value))
        return text

    @staticmethod
    def _normalize_role(role: str) -> str:
        """把 Java 侧的大写角色名转成 OpenAI 认的小写。

        🔴 Java 用 ``USER``/``ASSISTANT``/``SYSTEM``/``TOOL``，
        OpenAI 规范用 ``user``/``assistant``/``system``/``tool``。
        大写会被百炼拒（400）。
        """
        normalized = (role or "").strip().lower()
        mapping = {
            "user": "user",
            "assistant": "assistant",
            "system": "system",
            "tool": "tool",
        }
        return mapping.get(normalized, normalized or "user")

    # ---------------- 工具定义 ----------------

    def _tool_specs(self) -> Dict[str, AgentTool]:
        """Java 传入的工具，按名索引。"""
        return {tool.name: tool for tool in (self.context.tools or [])}

    def _has_vision_tool(self) -> bool:
        """本轮是否带了视觉工具（= Java 判定本轮有图片且 Agent 配了视觉模型）。"""
        for tool in (self.context.tools or []):
            if tool.name == VISION_TOOL_NAME:
                return True
        return False

    def _build_tool_definitions(self) -> List[Dict[str, Any]]:
        """组装 OpenAI 格式的 tools 定义。

        两类来源：
        1. **Java 传入的**插件 / 工作流工具 —— 原样转换，参数 schema 用 ``parameters``；
        2. **内置的知识库检索工具** —— 仅当 Agent 配置声明了知识库绑定时才暴露。

        🔴 知识库工具**按需暴露**：Agent 没绑知识库时不给模型这个工具，
        避免简单寒暄也去检索（每次检索都是一次花钱的向量库调用）。
        """
        definitions: List[Dict[str, Any]] = []

        for tool in (self.context.tools or []):
            if not tool.name:
                continue
            definitions.append({
                "type": "function",
                "function": {
                    "name": tool.name,
                    "description": tool.description or "",
                    "parameters": tool.parameters or {"type": "object", "properties": {}},
                },
            })

        if self._knowledge_enabled():
            definitions.append({
                "type": "function",
                "function": {
                    "name": KNOWLEDGE_TOOL_NAME,
                    "description": self._knowledge_description(),
                    "parameters": {
                        "type": "object",
                        "properties": {
                            "query": {"type": "string", "description": "检索词或问题原文"},
                            "topK": {"type": "integer", "description": "返回条数，默认由服务端决定"},
                        },
                        "required": ["query"],
                    },
                },
            })

        # 代码沙箱：与知识库同理是**按需暴露**的内置工具。
        # 不露出来模型就不会去调，也就不会产生沙箱计费。
        if self._sandbox_enabled():
            definitions.append({
                "type": "function",
                "function": {
                    "name": SANDBOX_TOOL_NAME,
                    "description": SANDBOX_TOOL_DESCRIPTION,
                    "parameters": SANDBOX_PARAMETERS,
                },
            })

        return definitions

    def _knowledge_description(self) -> str:
        """生成知识库工具的 description。

        🔴 **必须把「有哪些库」写进描述**：模型靠这个判断「这个问题要不要
        查库、查哪个范围」。只写「检索企业知识库」等于让模型盲猜 query，
        跨库结果也分不清哪条权威。

        数据来源：Java 在 ``extra.kbInfos`` 里带下来的
        ``[{name, description}, ...]``。拿不到就退回通用文案，
        不让描述变成空串——空 description 会让模型完全不知道该工具干嘛。
        """
        base = "检索企业知识库以回答事实性问题。"
        extra = self.config.extra or {}
        infos = extra.get("kbInfos")
        if not isinstance(infos, (list, tuple)) or not infos:
            return base + "参数 query 为检索词。"

        lines: List[str] = []
        for info in infos:
            if not isinstance(info, dict):
                continue
            name = (info.get("name") or "").strip()
            description = (info.get("description") or "").strip()
            if not name:
                continue
            lines.append(f"- {name}：{description}" if description else f"- {name}")

        if not lines:
            return base + "参数 query 为检索词。"
        return (
            base
            + "当前可检索的知识库：\n"
            + "\n".join(lines)
            + "\n参数 query 为检索词。"
        )

    def _knowledge_enabled(self) -> bool:
        """该 Agent 是否绑定了知识库。

        🔴 **判据是 ``extra.kbIds``**：核心 A 尚未落地时没有绑定表可查，
        只能用配置里显式声明的知识库 id 列表作为「有绑定」的信号。
        核心 A 接入后，这里换成查 ``kb_agent_binding``。
        """
        extra = self.config.extra or {}
        kb_ids = extra.get("kbIds")
        if isinstance(kb_ids, (list, tuple)):
            return len(kb_ids) > 0
        return bool(extra.get("knowledgeEnabled"))

    def _sandbox_enabled(self) -> bool:
        """该 Agent 是否可以用代码沙箱。

        🔴 **三重闸门缺一不可**：
        - ``settings.e2b_enabled``：服务级总闸，默认关闭
        - ``settings.e2b_api_key`` 非空：没 Key 调不通，露给模型只会每次都失败
        - SDK 已安装：容器里可能没装 ``e2b-code-interpreter``，
          露出来会变成「每次都报未安装」的噪音

        todo Agent 级开关（docs/73 第七章，归 agent 模块）：落地后这里应改为
        先读 ``extra.codeInterpreterEnabled``，显式 False 能压掉服务级总闸。
        现在只有服务级，意味着**打开后全平台所有 Agent 都能跑代码**。
        """
        if not settings.e2b_enabled:
            return False
        if not settings.e2b_api_key:
            return False
        return sandbox_is_available()

    def _prefetch_enabled(self) -> bool:
        """是否开启预检索。

        两级开关，Agent 级优先：

        - ``extra.prefetchKnowledge``：按 Agent 单独开。显式 ``False``
          能压掉全局开关，便于单个 Agent 回退。
        - ``settings.knowledge_prefetch_enabled``：服务级总闸，默认关闭。

        🔴 **默认关闭**：预检索对「你好」「谢谢」这类不需要事实的问题是一次纯浪费
        （多 50ms + 一次检索调用），而且把资料塞进 system 会让模型倾向于
        「不管问什么都先复述资料」。这是个有权衡的开关，不能替使用者默认决定。
        """
        if not self._knowledge_enabled():
            return False
        extra = self.config.extra or {}
        if "prefetchKnowledge" in extra:
            return bool(extra.get("prefetchKnowledge"))
        return bool(settings.knowledge_prefetch_enabled)

    def _last_user_text(self) -> str:
        """取本轮用户输入。预检索只用它做 query。"""
        for msg in reversed(self.context.messages or []):
            if (msg.role or "").upper() == "USER" and (msg.content or "").strip():
                return msg.content.strip()
        return ""

    async def _prefetch_knowledge(self) -> Tuple[List[Dict[str, Any]], List[Dict[str, Any]]]:
        """在第一次模型调用之前先检索一次。

        Returns:
            ``(命中切片, 待发送的 reference 事件)``。失败一律降级为两个空列表：
            预检索是加速手段，它挂了不该让对话失败，模型仍可自己调
            ``knowledge_search`` 工具（工具照常下发）。
        """
        query = self._last_user_text()
        if not query:
            return [], []

        extra = self.config.extra or {}
        kb_ids = extra.get("kbIds")
        if not isinstance(kb_ids, (list, tuple)):
            kb_ids = None

        try:
            result = await knowledge_service.search_for_agent(
                query=query,
                agent_id=self.config.agent_id,
                kb_ids=list(kb_ids) if kb_ids else None,
                # 限制条数：预检索是为了「少一轮往返」，塞太多切片会把
                # prompt 拉长，反而抵消掉省下的时间。
                top_k=settings.knowledge_prefetch_top_k,
                conversation_id=self.context.conversation_id,
            )
        except Exception as exc:  # noqa: BLE001 —— 预检索失败不影响主流程
            logger.warning("[agent] 预检索失败，降级为不预置上下文 reason=%s", exc)
            return [], []

        chunks = result.get("chunks") or []
        if not chunks:
            return [], []

        # 🔴 去重 + 预算截断：模型可以通过 topK 要大把切片（实测出现过 34 条、
        #    吃掉 16593 promptTokens），这里必须兜住，否则一次提问就把上下文撑爆。
        chunks, dropped = prepare_chunks(chunks)
        if dropped:
            logger.info("[agent] 预检索裁剪后保留 %d 条，丢弃 %d 条 traceId=%s",
                        len(chunks), dropped, current_trace_id() or "-")

        # 引用计数与「模型自己调工具」时保持同一口径，
        # 否则链路页上「引用 N 条」和前端渲染的引用卡片会对不上。
        self._reference_count += len(chunks)
        # source="prefetch" 且不带 toolCallId：这批引用是系统预检索产生的，
        # 模型此时还没发起任何工具调用。前端据此在「没有对应工具卡片」时
        # 单独渲染引用区块，而不是挂到某个不相干的工具下面。
        references = knowledge_service.build_reference_events(chunks, source="prefetch")
        logger.info("[agent] 预检索命中 %d 条，已省去至少一轮模型往返 traceId=%s",
                    len(chunks), current_trace_id() or "-")
        return chunks, references

    def _render_prefetched_context(self, chunks: List[Dict[str, Any]]) -> str:
        """把预检索结果渲染成一条 system 消息。

        🔴 明确告诉模型「这是系统预先检索的，不是用户给的」：
        不写清楚的话，模型会把资料当成用户陈述，答起来像是在复述用户的话。
        """
        lines = ["以下是系统根据用户问题预先检索到的知识库内容，可直接作为事实依据："]
        for index, chunk in enumerate(chunks, start=1):
            content = str(chunk.get("content") or "").strip()
            if not content:
                continue
            name = str(chunk.get("documentName") or "").strip()
            score = chunk.get("score")
            head = f"[{index}]"
            if name:
                head += f" {name}"
            if isinstance(score, (int, float)):
                head += f"（相似度 {score:.2f}）"
            lines.append(f"{head}\n{content}")
        if len(lines) == 1:
            return ""
        lines.append(
            "若以上内容足以回答，请直接作答并标注依据；"
            "若不足以回答，可继续调用 knowledge_search 工具检索。"
        )
        return "\n\n".join(lines)

    # ---------------- 工具执行（实现见 app/agent/tools.py）----------------

    def _tool_executor(self) -> "ToolExecutor":
        """按需构造工具执行器。

        刻意不放进 ``__init__``：它只在本轮真的要调工具时才需要，
        而绝大多数轮次（纯回答）根本不碰。构造是纯对象分配，没有 IO。
        """
        return ToolExecutor(
            config=self.config,
            context=self.context,
            # agentId 取 config 而非 context：工具调用的归属是「哪个 Agent」，
            # 那是装配时写进 agent_config 的；context 上没有这个字段。
            agent_id=self.config.agent_id,
        )

    # ---------------- 消息回灌（实现见 app/agent/messages.py）----------------

    @staticmethod
    def _merge_tool_calls(existing: List[ToolCallDelta],
                           incoming: List[ToolCallDelta]) -> List[ToolCallDelta]:
        """按 index 归并流式工具调用分片。"""
        return merge_tool_calls(existing, incoming)

    @staticmethod
    def _assistant_tool_call_message(tool_calls: List[ToolCallDelta],
                                      text: str) -> Dict[str, Any]:
        """构造「助手请求调用工具」的回灌消息。"""
        return assistant_tool_call_message(tool_calls, text)

    @staticmethod
    def _tool_result_message(call: ToolCallDelta, output: Any) -> Dict[str, Any]:
        """构造「工具执行结果」的回灌消息。"""
        return tool_result_message(call, output)

    def _accumulate_usage(self, usage: Optional[Dict[str, Any]]) -> None:
        """累加 token 用量。

        🔴 **只累加，不覆盖**：流式下 ``usage`` 只在最后一帧出现一次，
        但多轮 ReAct 时每轮都有一次 —— 必须累加，否则多轮对话的
        token 统计只有最后一轮的数字。
        """
        if not usage:
            return
        self._prompt_tokens += int(usage.get("prompt_tokens") or 0)
        self._completion_tokens += int(usage.get("completion_tokens") or 0)
        self._total_tokens += int(usage.get("total_tokens") or 0)
        # 🔴 推理 token 单独记（DeepSeek 的 completion_tokens_details.reasoning_tokens）。
        #    它已包含在 completion_tokens 里，不能再加一次——这里只做观测。
        details = usage.get("completion_tokens_details") or {}
        if isinstance(details, dict):
            self._reasoning_tokens += int(details.get("reasoning_tokens") or 0)

    def _build_done_payload(self, *, finish_reason: str, degraded: bool,
                            truncated: bool = False,
                            empty_body: bool = False) -> Dict[str, Any]:
        """构造 done 事件载荷。

        🔴 **字段名必须与 Java 侧 :meth:`AgentRunSummary.from` 对齐**：
        ``model`` / ``modelId`` / ``tokenUsage`` / ``durationMs`` / ``ttftMs`` /
        ``firstReasoningMs`` / ``promptTokens`` / ``completionTokens`` / ``totalTokens`` /
        ``llmCallCount`` / ``toolCallCount`` / ``referenceCount``。
        少一个 Java 侧就记不上库（该字段落 null）。
        """
        duration_ms = int((time.monotonic() - self._started_at) * 1000)
        token_usage = json.dumps({
            "promptTokens": self._prompt_tokens,
            "completionTokens": self._completion_tokens,
            "totalTokens": self._total_tokens,
            # 🔴 推理模型的 token 分两段：答案 + 思考过程。
            #    DeepSeek 的 completion_tokens_details.reasoning_tokens 是思考部分，
            #    折算成 completionTokens 时会被重复计一次——这里记原始值，
            #    落库时用 totalTokens 对账，不拿 completionTokens 推算。
            "reasoningTokens": self._reasoning_tokens,
        }, ensure_ascii=False)

        return {
            # 🔴 模型标识来自 Agent 配置（按 Agent 动态），没有配置就是空——
            #    不回落默认值，done 事件里的 model 要如实反映实际用的哪个模型
            "model": self.config.model_name,
            "modelId": self.config.model_id,
            "tokenUsage": token_usage,
            "durationMs": duration_ms,
            "ttftMs": self._ttft_ms if self._ttft_ms is not None else duration_ms,
            # 首响应：首个任意 token（含思维链）。
            # 🔴 与 ttftMs 并列下发，**不要**用它替换 ttftMs ——
            #    两者语义不同，下游统计要能分别取用：
            #    对外看首响应，对内看答案开始时间。
            #    兜底口径同 ttftMs：没有任何 token 时用 duration，表示「一直没响应」。
            "firstReasoningMs": (self._first_reasoning_ms
                                 if self._first_reasoning_ms is not None else duration_ms),
            # 🔴 本轮是否**一个 token 都没产出**。
            #
            # 为什么需要它：上面两项在无 token 时会兜底成 duration_ms，
            # 于是 firstTokenMs == durationMs 有两种完全不同的解释：
            #   - 单 token 回答（第一个字就是全文）
            #   - 压根没出 token（模型只吐了被过滤的工具调用标记）
            # 只看时间戳无法区分，而后者是**质量问题**，必须能被单独识别出来。
            #
            # 用独立布尔而不是让时间字段落 null：落 null 会改掉既有统计口径
            # （AVG 会更低），而这里只是**增加**一个信号，不影响任何现有字段。
            "noToken": self._first_reasoning_ms is None,
            "promptTokens": self._prompt_tokens,
            "completionTokens": self._completion_tokens,
            "totalTokens": self._total_tokens,
            "reasoningTokens": self._reasoning_tokens,
            "llmCallCount": self._llm_call_count,
            "toolCallCount": self._tool_call_count,
            # 🔴 新增字段：工具失败次数。Java 侧 AgentRunSummary 已同步解析，
            #    落库到 agent_trace.tool_failed_count，链路页据此提示「这轮有工具失败」。
            #    全 0 时前端不显示，不改变既有观感。
            "toolFailedCount": self._tool_failed_count,
            "referenceCount": self._reference_count,
            "finishReason": finish_reason,
            # degraded=true 表示工具轮数触顶后降级为直接回答，前端可据此提示
            "degraded": degraded,
            # 本次输出是否被 max_tokens 截断（finish_reason=length）。
            # 推理模型常把预算全花在思考上，截断时正文可能为空。
            "truncated": truncated,
            # 正文是否为空。为 true 时前端不该只显示一个空气泡，
            # 必须给出可操作的提示（换模型 / 简化问题 / 调大上限）。
            "emptyBody": empty_body,
        }
