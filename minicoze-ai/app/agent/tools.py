"""工具执行器：把一次工具调用变成 SSE 事件。

从 ``runtime.py`` 拆出来（原文件 934 行，一个类里塞了模型循环、工具执行、
消息回灌、统计收尾四件事）。本模块只负责「执行一次工具调用并产出事件」，
不关心 ReAct 循环怎么转。

———— 两条硬约束（搬过来时原样保留）————
1. 🔴 **工具失败不中断整轮**：失败信息作为 tool_result 回灌给模型，
   让模型自己决定是换参数重试还是直接回答。
2. 🔴 **reference 事件必须在 tool_result 之后发**：前端靠这个顺序
   把引用挂在刚结束的那次工具调用下。
"""

from __future__ import annotations

import logging
import time
from typing import Any, AsyncIterator, Dict, List, Optional, Tuple

from app.agent.context import prepare_chunks
from app.agent.events import RuntimeEvent
from app.agent.sandbox import SANDBOX_TOOL_NAME, SandboxRunner
from app.agent.schema import AgentConfig, AgentRuntimeContext, AgentTool, SseEventType
from app.client.llm import ToolCallDelta
from app.client.vision import describe_image
from app.core.trace import current_trace_id
from app.core.turn import current_user_message_id
from app.knowledge import service as knowledge_service

logger = logging.getLogger("minicoze-ai.agent.tools")

#: 知识库检索工具名。🔴 这是 Python 侧的**内置**工具（检索实现是回调核心 B），
#: 不由 Java 传入 —— Java 传入的 tools 只有插件与工作流两类。
KNOWLEDGE_TOOL_NAME = "knowledge_search"

#: 视觉理解工具名。与知识库工具同类：Python 侧内置，实现是回调核心 E。
#:
#: 为什么不让它走核心 F 的 plugin_invoke 通道：那个通道的语义是「转发回 Python
#: 执行」，而视觉的实际工作在 Java（图片在 OSS、凭据在 model_config）。
#: 走那条路会变成 Java→Python→Java 的三角往返，白白多两次跨进程。
#:
#: 代价：这类调用不会进 plugin_invocation 表，只在 tool_call/tool_result
#: 事件与两侧日志里可见。这是有意的取舍，已记在 docs/77。
VISION_TOOL_NAME = "vision__describe_image"


class ToolExecutor:
    """执行工具调用。

    刻意不持有 AgentRuntime 引用：依赖收窄成 ``config`` / ``context`` /
    ``agent_id`` 三项 + 一个取 message_id 的回调。这样它能在测试里被单独构造，
    不必先造一个完整的 AgentRuntime（含 LLM 客户端、计时器等无关状态）。
    """

    def __init__(
        self,
        *,
        config: AgentConfig,
        context: AgentRuntimeContext,
        agent_id: Optional[int],
    ) -> None:
        self.config = config
        self.context = context
        self.agent_id = agent_id
        # 🔴 刻意**不再**持有 reference_count / tool_failed 这类「本次调用的结果」。
        #
        # 此前它们是实例属性：execute() 开始时置位、结束时可读。
        # 单线程串行时没问题，但一旦并行执行多个工具，两个协程会互相覆盖
        # （A 失败置 True，B 成功的开头又把它置 False，失败就丢了）。
        # 改为把结果随事件一起产出（见 ToolOutcome），实例保持无状态，
        # 并发安全由「不可变」而非「加锁」保证。
        #
        # config / context / agent_id 三个字段在整个执行期内只读，并发安全。

    async def execute(
        self,
        call: ToolCallDelta,
        tool_specs: Dict[str, AgentTool],
        call_id: str,
    ) -> AsyncIterator[Any]:
        """执行一次工具调用，产出 tool_call / tool_result / reference 事件。

        结果（是否失败、产生几条引用）随 TOOL_RESULT 事件的载荷一起产出，
        不再写实例属性 —— 见 __init__ 的注释。
        """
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
                output, references = await self._run_knowledge_tool(arguments, call_id)
            elif tool_name == SANDBOX_TOOL_NAME:
                output = await self._run_sandbox_tool(arguments)
                references = []
            elif tool_name == VISION_TOOL_NAME:
                output = await self._run_vision_tool(arguments)
                references = []
            else:
                output = await self._run_external_tool(
                    tool_name, arguments, tool_specs, call_id)
                references = []
        except Exception as exc:  # noqa: BLE001 —— 工具失败不中断整轮
            logger.warning("[runtime] 工具执行失败 toolName=%s reason=%s", tool_name, exc)
            yield RuntimeEvent(SseEventType.TOOL_RESULT, {
                "toolCallId": call_id,
                "toolName": tool_name,
                "status": "FAILED",
                "output": None,
                "error": str(exc),
                "durationMs": int((time.monotonic() - started) * 1000),
            })
            return

        duration_ms = int((time.monotonic() - started) * 1000)

        # 「工具跑了但业务失败」（Java 侧返回 success=false）与「工具没跑起来」
        # 对用户是同一件事：这次调用没拿到结果。此前只在异常分支计失败，
        # 业务失败会带着 {"error": ...} 的 output 却记成 SUCCESS，
        # 于是链路页显示「这轮工具全部成功」，而实际上一个都没成。
        failed = isinstance(output, dict) and bool(output.get("error"))
        if failed:
            logger.warning("[runtime] 工具业务失败 toolName=%s error=%s",
                           tool_name, output.get("error"))

        # 🔴 顺序：先 tool_result，再 reference。
        #    前端靠这个顺序把「引用」挂在刚结束的那次工具调用下。
        #    status 同时承载了「这次调用成不成」，调用方按 status 累计失败数，
        #    不再依赖实例属性（那在并行下会互相覆盖）。
        yield RuntimeEvent(SseEventType.TOOL_RESULT, {
            "toolCallId": call_id,
            "toolName": tool_name,
            "status": "FAILED" if failed else "SUCCESS",
            "output": output,
            "error": (output.get("error") if failed else None),
            "durationMs": duration_ms,
        })
        for reference in references:
            yield RuntimeEvent(SseEventType.REFERENCE, reference)

    async def _run_knowledge_tool(
        self, arguments: Dict[str, Any], call_id: str
    ) -> Tuple[Any, List[Dict[str, Any]]]:
        """执行知识库检索工具。

        检索失败**不抛异常**（:func:`knowledge_service.search_for_agent` 内部已降级），
        返回空结果 + 不可用标记，模型会知道自己没检索到内容。

        ``call_id`` 只用于给产出的引用打上归属（``reference.toolCallId``），
        不参与检索本身。
        """
        query = str(arguments.get("query") or "").strip()
        if not query:
            raise ValueError("query 不能为空")

        top_k = arguments.get("topK")
        # 🔴 extra.kbIds 是核心 A 装配时带下来的绑定库列表；
        #    传了就走「显式指定库」，没传只给 agentId → 对端按绑定表自动取该 Agent
        #    全部 enabled 库（RAG 文档 §2.12：kbIds 与 agentId 二选一，空数组等同不传）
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

        # 🔴 去重 + 预算截断。topK 是**模型自己在工具参数里指定的**，
        #    它可以要 30 条——实测出现过 34 条引用吃掉 16593 promptTokens。
        #    不在这里兜住，一次工具调用就能把上下文撑到下一轮必超长。
        chunks, dropped = prepare_chunks(chunks)
        if dropped:
            logger.info("[runtime] 知识库工具结果裁剪 保留=%d 丢弃=%d",
                        len(chunks), dropped)

        # 带上 tool_call_id：这批引用是**这次工具调用**产生的。
        # 不带的话前端只能按「最后一个知识库工具」猜归属，多引用场景必挂错卡片。
        references = knowledge_service.build_reference_events(
            chunks, tool_call_id=call_id, source="tool")
        if not result.get("available"):
            return {"chunks": [], "available": False, "message": "知识库检索不可用"}, []
        payload: Dict[str, Any] = {"chunks": chunks, "available": True}
        if dropped:
            # 必须告诉模型「还有内容因长度限制没给你」，否则它会以为自己
            # 已经看到全部检索结果，给出过度自信的错误答案。
            payload["message"] = (
                f"另有 {dropped} 条检索结果因上下文长度限制未展示；"
                "如需更多可缩小检索范围后再查。"
            )
        return payload, references

    async def _run_sandbox_tool(self, arguments: Dict[str, Any]) -> Dict[str, Any]:
        """执行代码沙箱工具（内置，直接调 E2B，不回调 Java）。

        🔴 **刻意不再包 try/except**：
        - ``execute()`` 外层已有兜底（见上面那个 except）
        - ``SandboxRunner.run()`` 自身保证永不抛
        三层 try 只会让失败原因难以定位，而收益为零。

        与 ``_run_knowledge_tool`` 的差别是**不产出引用**：
        沙箱执行没有「来源」概念，前端不该给它挂引用卡片。
        """
        code = arguments.get("code")
        if not isinstance(code, str) or not code.strip():
            # 抛出去由 execute() 折成 FAILED 回灌，模型看到后能自己改参数
            raise ValueError("code 不能为空")
        return await SandboxRunner().run(code)

    async def _run_vision_tool(self, arguments: Dict[str, Any]) -> Dict[str, Any]:
        """带着问题看图（内置，回调核心 E 执行）。

        messageId 从**服务端上下文**取，不从 args 取：args 是模型可控的内容，
        一旦允许它指定 messageId，就等于允许它指向别人的消息去读图。
        """
        message_id = current_user_message_id()
        if message_id is None:
            raise RuntimeError("缺少本轮消息上下文，无法定位图片")

        question = arguments.get("question")
        if not isinstance(question, str) or not question.strip():
            # 抛出去由 execute() 折成 FAILED 回灌，模型看到后能自己把问题写具体
            raise ValueError("question 不能为空，请给出针对图片的具体问题")

        image_index = arguments.get("image_index")
        if image_index is not None and not isinstance(image_index, int):
            image_index = None

        result = await describe_image(
            message_id=int(message_id),
            question=question.strip(),
            image_index=image_index,
            trace_id=current_trace_id(),
        )
        if not result.get("available"):
            # 「不可用」不是失败：Agent 没配视觉模型、或图里没内容，
            # 都该如实告诉模型，让它自己决定怎么向用户解释，而不是重试到超时
            return {"available": False, "reason": result.get("reason") or "视觉能力不可用"}
        return {"available": True, "answer": result.get("text")}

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

        if is_workflow_tool(tool_name):
            # 工作流：__workflow__${workflow.code}
            client = WorkflowClient()
            # 🔴 workflowId = workflow.id，由 Java 组装工具时通过 refId 传下来
            #    （Python 不查库；工具名后缀只是 code，不是 id）
            workflow_id = self._ref_id_of(tool_name, tool_specs, what="工作流")
            try:
                # 🔴 必须传 agentId：核心 C 用它选执行版本（有值→最新发布快照，
                #    空值→草稿）。不传虽然不报错，但「发布」这个动作对 Agent 完全无效。
                data = await client.run(
                    workflow_id=workflow_id,
                    version_no=getattr(tool_specs[tool_name], "workflow_version_no", None),
                    tool_call_id=tool_call_id,
                    input_params=arguments,
                    message_id=self._tool_message_id(),
                    agent_id=self.agent_id,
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
        # 🔴 pluginCode 同样由 Java 下发。工具名是两段拼接，
        #    没有前缀就只能按第一个 __ 盲切 —— 那依赖「plugin.code 与 tool.code
        #    都不含 __」这个命名约定，而约定只能靠数据库约束维持，
        #    挡不住没跑迁移的环境。精确剥离是兜底，不要因为约束生效就删掉。
        spec = tool_specs.get(tool_name)
        plugin_code = getattr(spec, "plugin_code", None) if spec else None
        client = PluginClient()
        try:
            data = await client.invoke(
                tool_name=tool_name,
                plugin_id=plugin_id,
                agent_id=self.agent_id,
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
