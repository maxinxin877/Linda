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

import json
import logging
import time
from typing import Any, AsyncIterator, Dict, List, Optional, Tuple

from app.agent.schema import (
    AgentConfig,
    AgentRunRequest,
    AgentTool,
    SseEventType,
)
from app.agent.text_guard import ToolCallMarkupFilter
from app.client.llm import LlmClient, ToolCallDelta
from app.core.config import settings
from app.core.trace import current_trace_id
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


class RuntimeEvent:
    """运行时产出的一帧事件。

    刻意用一个轻量类而不是 pydantic 模型：这是**内部**流转结构，
    转成对外契约（``{type,data}``）由 router 负责。
    """

    __slots__ = ("type", "data")

    def __init__(self, type_: str, data: Optional[Dict[str, Any]] = None) -> None:
        self.type = type_
        self.data = data or {}

    def __repr__(self) -> str:  # pragma: no cover - 调试用
        return f"RuntimeEvent(type={self.type!r}, data={self.data!r})"


class AgentRuntime:
    """一次 Agent 执行的运行时。**每个请求 new 一个**，内部不持有跨请求状态。"""

    def __init__(self, request: AgentRunRequest) -> None:
        self.request = request
        self.context = request.context
        self.config: AgentConfig = self.context.agent_config or AgentConfig()
        self.tool_call_limit = request.tool_call_limit_or_default()
        self.timeout_seconds = request.timeout_seconds_or_default()

        # 🔴 模型连接信息**按 Agent 动态取**（base_url / api_key / model_name），
        #    来自核心 E 装配的 agent_config —— 不同 Agent 可挂不同服务商，
        #    用固定配置项就锁死成一家了。
        self.llm = LlmClient(
            base_url=self.config.base_url,
            api_key=self.config.api_key,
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
        self._ttft_ms: Optional[int] = None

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
            async for event in self._run():
                yield event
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
                max_tokens=self._effective_max_tokens,
            ):
                if delta.content:
                    if self._ttft_ms is None:
                        self._ttft_ms = int((time.monotonic() - self._started_at) * 1000)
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

            # 🔴 触顶后的那一轮**不再执行工具**，直接收尾。
            #    这一轮请求里没带 tools，正常模型不会返回 tool_calls；但若它偏偏
            #    返回了（模型异常 / 上游 mock / 被注入的指令），继续执行就等于
            #    「工具轮数上限失效」——无限循环，服务被打满。
            if degraded or not tool_calls:
                if degraded and tool_calls:
                    logger.warning("[runtime] 工具轮数触顶(%d)后模型仍请求工具，"
                                   "已忽略并直接收尾", self.tool_call_limit)
                    # 🔴 finishReason 不能沿用模型的 "tool_calls"：
                    #    那会让前端以为「工具调用中断」，实际是我们主动收尾的。
                    #    用 "tool_limit" 明示「因工具轮数触顶而结束」。
                    effective_reason = "tool_limit"
                else:
                    effective_reason = finish_reason or "stop"
                if degraded:
                    logger.info("[runtime] 工具轮数触顶(%d)，已降级为直接回答",
                                self.tool_call_limit)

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
            for call in tool_calls:
                output = None
                # 🔴 toolCallId 必须回传给 Java：plugin_invocation.tool_call_id 与
                #    workflow_run.tool_call_id 都是 NOT NULL，且用于配对 SSE 事件
                call_id = call.id or f"call_{call.index}"
                async for event in self._execute_tool(call, tool_specs, call_id):
                    if event.type == SseEventType.TOOL_RESULT:
                        output = event.data.get("output")
                    yield event
                # 工具结果回灌，让模型基于结果继续。
                # 🔴 失败时 output 为 None —— 回灌一条明确的失败说明，
                #    模型才知道「工具没跑成」而不是「工具返回了空」。
                messages.append(self._tool_result_message(call, output))

    # ---------------- 上下文组装 ----------------

    def _build_messages(self) -> List[Dict[str, Any]]:
        """组装发给大模型的消息列表（OpenAI 格式）。

        顺序：system → 历史 → 本轮输入（历史已在 context.messages 中按时间正序）。
        """
        messages: List[Dict[str, Any]] = []

        system_prompt = self._render_variables(self.config.system_prompt or "")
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

        # 引用计数与「模型自己调工具」时保持同一口径，
        # 否则链路页上「引用 N 条」和前端渲染的引用卡片会对不上。
        self._reference_count += len(chunks)
        references = knowledge_service.build_reference_events(chunks)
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

    # ---------------- 工具执行 ----------------

    async def _execute_tool(self, call: ToolCallDelta,
                             tool_specs: Dict[str, AgentTool],
                             call_id: str) -> AsyncIterator[RuntimeEvent]:
        """执行一次工具调用，产出 tool_call / tool_result / reference 事件。"""
        tool_name = call.name or ""
        arguments = call.parsed_arguments()

        yield RuntimeEvent(SseEventType.TOOL_CALL, {
            "toolCallId": call_id,
            "toolName": tool_name,
            "arguments": arguments,
        })

        started = time.monotonic()
        try:
            if tool_name == KNOWLEDGE_TOOL_NAME:
                output, references = await self._run_knowledge_tool(arguments)
                self._reference_count += len(references)
            else:
                output = await self._run_external_tool(tool_name, arguments, tool_specs, call_id)
                references = []
        except Exception as exc:  # noqa: BLE001 —— 工具失败不中断整轮
            logger.warning("[runtime] 工具执行失败 toolName=%s reason=%s", tool_name, exc)
            self._tool_call_count += 1
            # 🔴 单独记失败次数：toolCallCount 记的是「调用了几次」，
            #    全失败时它也 > 0，只看这个数无法判断这轮是否健康。
            #    没有这个计数，链路上会显示「成功 + 有工具调用」，
            #    而实际上工具一个都没跑成 —— 用户排查时会以为是工具没被调用。
            self._tool_failed_count += 1
            yield RuntimeEvent(SseEventType.TOOL_RESULT, {
                "toolCallId": call_id,
                "toolName": tool_name,
                "status": "FAILED",
                "output": None,
                "error": str(exc),
                "durationMs": int((time.monotonic() - started) * 1000),
            })
            return

        self._tool_call_count += 1
        duration_ms = int((time.monotonic() - started) * 1000)

        # 🔴 顺序：先 tool_result，再 reference。
        #    前端靠这个顺序把「引用」挂在刚结束的那次工具调用下。
        yield RuntimeEvent(SseEventType.TOOL_RESULT, {
            "toolCallId": call_id,
            "toolName": tool_name,
            "status": "SUCCESS",
            "output": output,
            "error": None,
            "durationMs": duration_ms,
        })
        for reference in references:
            yield RuntimeEvent(SseEventType.REFERENCE, reference)

    async def _run_knowledge_tool(self, arguments: Dict[str, Any]) -> Tuple[Any, List[Dict[str, Any]]]:
        """执行知识库检索工具。

        检索失败**不抛异常**（:func:`knowledge_service.search_for_agent` 内部已降级），
        返回空结果 + 不可用标记，模型会知道自己没检索到内容。
        """
        query = str(arguments.get("query") or "").strip()
        if not query:
            raise ValueError("query 不能为空")

        top_k = arguments.get("topK")
        # 🔴 extra.kbIds 是核心 A 装配时带下来的绑定库列表；
        #    传了就走「显式指定库」，没传只给 agentId → 对端按绑定表自动取该 Agent 全部 enabled 库
        #    （RAG 文档 §2.12：kbIds 与 agentId 二选一，空数组等同不传）
        extra = self.config.extra or {}
        kb_ids = extra.get("kbIds")
        if not isinstance(kb_ids, (list, tuple)):
            kb_ids = None

        result = await knowledge_service.search_for_agent(
            query=query,
            agent_id=self.config.agent_id,
            kb_ids=list(kb_ids) if kb_ids else None,
            top_k=int(top_k) if isinstance(top_k, (int, float)) else None,
            # 🔴 透传会话 ID 供 retrieve_trace 对账（RAG 文档 §2.12 双通道）
            conversation_id=self.context.conversation_id,
        )

        chunks = result.get("chunks") or []
        references = knowledge_service.build_reference_events(chunks)
        if not result.get("available"):
            return {"chunks": [], "available": False, "message": "知识库检索不可用"}, []
        return {"chunks": chunks, "available": True}, references

    async def _run_external_tool(self, tool_name: str, arguments: Dict[str, Any],
                                 tool_specs: Dict[str, AgentTool],
                                 tool_call_id: str) -> Any:
        """执行外部工具（插件 / 工作流）—— 回调 Java。

        🔴 未知工具名直接报错：说明 Java 传来的 tools 与模型的调用不匹配，
        静默返回空会让模型拿到一个「成功但没结果」的假象，比报错更容易误导。

        🔴 **按工具名前缀选 client**（2026-10-20 审计 B3 定案）：
        插件与工作流是核心 F / 核心 C 各自定义的独立接口，入参与返回结构
        都不同（工作流多一个 ``runId``），不能混流到一个通用工具入口。
        """
        if tool_name not in tool_specs:
            raise ValueError(f"未注册的工具: {tool_name}")

        from app.client.tool import (
            PluginClient,
            ToolExecutionUnavailable,
            WorkflowClient,
            is_workflow_tool,
        )

        agent_id = self.config.agent_id

        if is_workflow_tool(tool_name):
            # 工作流：__workflow__${workflow.code}
            client = WorkflowClient()
            # 🔴 workflowId = workflow.id，由 Java 组装工具时通过 refId 传下来
            #    （Python 不查库；工具名后缀只是 code，不是 id）
            workflow_id = self._workflow_id_of(tool_name, tool_specs, arguments)
            try:
                # 🔴 不传 agentId：核心 C 的 workflow_run 表没有 agent_id 列，
                #    传过去也落不了库。「哪个 Agent 跑的」靠 trace_id 反查 agent_trace。
                data = await client.run(
                    workflow_id=workflow_id,
                    tool_call_id=tool_call_id,
                    input_params=arguments,
                    message_id=self._tool_message_id(),
                )
            except ToolExecutionUnavailable as exc:
                raise RuntimeError(str(exc)) from exc
            finally:
                await client.aclose()
            # 工作流结果在 result 字段里（与插件的 data 字段刻意不同）
            return data.get("result") if data.get("success") else {
                "error": (data.get("result") or {}).get("error") or "工作流执行失败"
            }

        # 插件：${plugin.code}__${tool.code}
        # 🔴 pluginId = plugin.id，由 Java 组装工具时通过 refId 传下来
        #    （Python 不查库；工具名里只有 code，没有 id）
        plugin_id = self._ref_id_of(tool_name, tool_specs, what="插件")
        # 🔴 pluginCode 同样由 Java 下发（本回合新增）。工具名是两段拼接，
        #    没有前缀就无法在 plugin.code == tool.code 时正确反推 tool.code，
        #    内置的 http__request / math__calculator 正好踩中这个坑。
        spec = tool_specs.get(tool_name)
        plugin_code = getattr(spec, "plugin_code", None) if spec else None
        client = PluginClient()
        try:
            data = await client.invoke(
                tool_name=tool_name,
                plugin_id=plugin_id,
                agent_id=agent_id,
                tool_call_id=tool_call_id,
                args=arguments,
                # 与工作流同源：让核心 F 把 message_id 落进 plugin_invocation
                message_id=self._tool_message_id(),
                plugin_code=plugin_code,
            )
        except ToolExecutionUnavailable as exc:
            raise RuntimeError(str(exc)) from exc
        finally:
            # ⚠️ 必须关闭：httpx.AsyncClient 持有连接池，不关会漏连接
            await client.aclose()

        # success=false 是「工具跑了但失败」，结果体里带 error，回灌给模型
        if not data.get("success"):
            return {"error": data.get("error") or "工具执行失败"}
        return data.get("data")

    def _workflow_id_of(self, tool_name: str, tool_specs: Dict[str, AgentTool],
                        arguments: Dict[str, Any]) -> int:
        """取工作流业务主键（核心 C 的 ``workflowId``）。"""
        return self._ref_id_of(tool_name, tool_specs, what="工作流")

    def _ref_id_of(self, tool_name: str, tool_specs: Dict[str, AgentTool],
                   *, what: str) -> int:
        """取工具指向的业务主键（插件 → plugin.id，工作流 → workflow.id）。

        🔴 **唯一来源是 Java 传入的 ``refId``**：两边的接口要的都是雪花主键
        （``plugin.id`` / ``workflow.id``），而工具名里只有 ``code``——
        code 不是 id，把工具名当 id 发过去对面必然查不到。

        🔴 **不从模型入参里取**：那是让模型生成雪花 ID，模型只会瞎编一个数字，
        比查不到更糟（错的对象被执行）。
        """
        spec = tool_specs.get(tool_name)
        ref_id = getattr(spec, "ref_id", None) if spec else None
        if not ref_id:
            raise ValueError(
                f"{what}工具缺少 refId: {tool_name}。"
                f"Java 侧组装 tools 时必须带上{'插件 id' if what == '插件' else '工作流 id'}。")
        return int(ref_id)

    def _tool_message_id(self) -> Optional[int]:
        """本轮 user 消息 id，用于工具调用回填流水。

        来源：Java 在 ``AgentRuntimeContext.userMessageId`` 里下发。
        Python 只**透传**，不解释、不落库——``plugin_invocation`` /
        ``workflow_run`` 都是 Java 侧的表，写它们不是本进程的职责。

        🔴 是 **user** 不是 assistant：工具流水要回答的是「用户问了什么导致这次
        调用」，锚在 user 消息上才对得上对话记录；assistant 占位消息 id 只在
        Java 进程内用于流末 UPDATE 和 start 帧下发，出进程没有意义。

        🔴 不是 ``conversation_id``：一次会话有多轮、多条消息，历史回放要定位到
        具体那一轮，用会话 id 指不准。
        """
        return self.context.user_message_id

    # ---------------- 消息回灌 ----------------

    @staticmethod
    def _merge_tool_calls(existing: List[ToolCallDelta],
                           incoming: List[ToolCallDelta]) -> List[ToolCallDelta]:
        """按 index 归并流式到达的工具调用分片。

        🔴 **必须按 index 归并**：流式下同一次调用的 id/name/arguments
        分多帧到达，每帧只带一部分。按 index 归并才不会把不同调用的分片混在一起。
        """
        merged: Dict[int, ToolCallDelta] = {call.index: call for call in existing}
        for call in incoming:
            current = merged.get(call.index)
            if current is None:
                merged[call.index] = ToolCallDelta(
                    id=call.id,
                    name=call.name,
                    arguments=call.arguments,
                    index=call.index,
                )
                continue
            if call.id:
                current.id = call.id
            if call.name:
                current.name += call.name
            if call.arguments:
                current.arguments += call.arguments
        return [merged[key] for key in sorted(merged)]

    @staticmethod
    def _assistant_tool_call_message(tool_calls: List[ToolCallDelta],
                                      text: str) -> Dict[str, Any]:
        """构造「助手请求调用工具」的消息，用于回灌。"""
        return {
            "role": "assistant",
            "content": text or None,
            "tool_calls": [
                {
                    "id": call.id or f"call_{call.index}",
                    "type": "function",
                    "function": {
                        "name": call.name,
                        "arguments": call.arguments or "{}",
                    },
                }
                for call in tool_calls
            ],
        }

    @staticmethod
    def _tool_result_message(call: ToolCallDelta, output: Any) -> Dict[str, Any]:
        """构造「工具执行结果」的消息，用于回灌。

        ⚠️ ``content`` 必须是字符串：OpenAI 兼容接口在 tool 消息里
        只接受字符串或 content 数组，给 dict 会被拒。

        🔴 ``output`` 为 None 表示工具执行失败（事件里已带 error），
        这里必须回灌一句明确的失败说明 —— 回灌空字符串会让模型以为
        「工具成功执行但没有返回内容」，从而编造一个答案。
        """
        if output is None:
            content = json.dumps({"error": "工具执行失败，未返回结果"}, ensure_ascii=False)
        elif isinstance(output, str):
            content = output
        else:
            content = json.dumps(output, ensure_ascii=False)
        return {
            "role": "tool",
            "tool_call_id": call.id or f"call_{call.index}",
            "name": call.name,
            "content": content,
        }

    # ---------------- 统计与 done ----------------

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
        ``promptTokens`` / ``completionTokens`` / ``totalTokens`` /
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
