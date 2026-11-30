"""跨进程契约：Java → Python 的请求体，以及 Python → Java 的 6 类事件。

🔴 **字段名必须与 Java 侧逐字一致**（``com.minicoze.server.common.model.AgentRuntimeContext``），
改一个字母就是 400。Java 侧用 Jackson 序列化，camelCase 直出，
所以这里也用 camelCase 作为 Python 字段名（**不要**再用 alias 二次转换）。

———— 契约的两端 ————
- 请求：``POST /internal/agent/run``，体为 :class:`AgentRunRequest`
- 响应：NDJSON，一行一个 :class:`AgentStreamEvent`

———— 事件类型 :class:`SseEventType` ————
Python 只发 6 类，``start`` 由 Java 发（conversationId / messageId / seq
必须等落库后才知道，Python 无从知晓）。
"""

from __future__ import annotations

import json
from typing import Any, Dict, List, Optional

from pydantic import BaseModel, Field

__all__ = [
    "SseEventType",
    "AgentConfig",
    "AgentMessage",
    "AgentTool",
    "AgentRuntimeContext",
    "AgentRunRequest",
    "AgentStreamEvent",
    "TOOL_CALL_LIMIT_DEFAULT",
    "TIMEOUT_SECONDS_DEFAULT",
]

#: 工具调用轮数上限默认值（与 Java 侧 AgentRunRequestDTO 一致）
TOOL_CALL_LIMIT_DEFAULT = 3

#: 执行超时秒数默认值（与 Java 侧 AgentRunRequestDTO 一致）
TIMEOUT_SECONDS_DEFAULT = 300


class SseEventType:
    """事件类型常量，与 Java 侧 ``com.minicoze.server.common.constant.SseEventType`` 一致。"""

    #: 会话与消息 id 就绪 —— **由 Java 发**，Python 绝不发
    START = "start"
    #: 增量 token
    TOKEN = "token"
    #: 工具调用开始
    TOOL_CALL = "tool_call"
    #: 工具执行结果
    TOOL_RESULT = "tool_result"
    #: 知识库引用
    REFERENCE = "reference"
    #: 流式结束
    DONE = "done"
    #: 出错
    ERROR = "error"


class AgentConfig(BaseModel):
    """Agent 配置。🔴 全部字段都可能为 ``None``（Java 侧占位实现就会传 null）。

    :param agent_id:      核心 A 的 agent.id
    :param version_id:    本次使用的版本 id
    :param model_id:      基础 D 的 model_config.id
    :param model_name:    实际调用模型标识（如 ``qwen-plus``）
    :param base_url:      模型服务商的 OpenAI 兼容端点（不含 ``/chat/completions``）。
                          🔴 **按 Agent 动态下发**，不同 Agent 可挂不同服务商
    :param api_key:       上游 API Key 明文（基础 D 解密后给出）。
                          ⚠️ 内部契约字段，**禁止进日志**；Python 只用于
                          拼 ``Authorization: Bearer``
    :param system_prompt: 系统提示词
    :param temperature:   采样温度
    :param top_p:         核采样阈值。与 temperature 同级，**不是**放进 ``extra``
    :param max_tokens:    单次生成上限
    :param model_provider: 模型供应商标识（仅展示与排障，不参与调用）
    :param protocol:      接入协议：``openai``（默认）/ ``anthropic``。
                          🔴 **参与调用**：决定端点路径、鉴权头、请求体结构与
                          流式帧解析方式。为空或未知值按 openai 处理
                          （历史数据的 model_config 没这个字段，判错会让存量
                          Agent 全部不可用）
    :param extra:         其余透传参数（如 knowledgeEnabled / kbIds / kbInfos）
    """

    agent_id: Optional[int] = Field(default=None, alias="agentId")
    version_id: Optional[int] = Field(default=None, alias="versionId")
    model_id: Optional[int] = Field(default=None, alias="modelId")
    model_name: Optional[str] = Field(default=None, alias="modelName")
    base_url: Optional[str] = Field(default=None, alias="baseUrl")
    api_key: Optional[str] = Field(default=None, alias="apiKey")
    system_prompt: Optional[str] = Field(default=None, alias="systemPrompt")
    temperature: Optional[float] = Field(default=None)
    # 🔴 不加这个字段不会报错，只会被下面的 extra="allow" 静默吞掉，
    #    表现为「Java 配了 topP 但上游请求里没有」——极难排查。
    top_p: Optional[float] = Field(default=None, alias="topP")
    max_tokens: Optional[int] = Field(default=None, alias="maxTokens")
    model_provider: Optional[str] = Field(default=None, alias="modelProvider")
    # 🔴 与 model_provider 不同，这个字段**参与调用**，不能当展示信息忽略。
    #    不加的话会被 extra="allow" 静默吞掉，表现为「配了 anthropic 但还在按
    #    OpenAI 拼端点」——报 404 却看不出原因。
    protocol: Optional[str] = Field(default=None, alias="protocol")
    extra: Optional[Dict[str, Any]] = Field(default=None)

    # 🔴 protected_namespaces 必须置空：pydantic 默认把 ``model_`` 前缀视为
    #    受保护命名空间，而本类是**跨语言契约**，字段名注定是 model_id /
    #    model_name / model_provider（与 Java 的 modelId/modelName/modelProvider
    #    一一对应），改不了。不置空只是刷 3 条 UserWarning，不影响行为，
    #    但会淹没真正有价值的告警。
    model_config = {
        "populate_by_name": True,
        "extra": "allow",
        "protected_namespaces": (),
    }


class AgentMessage(BaseModel):
    """一条消息。

    :param role:    USER / ASSISTANT / SYSTEM / TOOL
    :param content: 已聚合的完整文本（**不是增量**）
    :param name:    工具消息时为工具名
    """

    role: str
    content: Optional[str] = None
    name: Optional[str] = None

    model_config = {"populate_by_name": True, "extra": "allow"}


class AgentTool(BaseModel):
    """一个可用工具。

    🔴 **由 Java 组装后传入，Python 不查绑定表**——可脱库单测，
    也不会因绑定表变更导致行为漂移。

    工具名编码：插件 ``${plugin.code}__${tool.code}``；
    工作流 ``__workflow__${workflow.code}``（用 code 不是版本 id——
    一期没有版本表，code 全局唯一，软删后仍占用）。

    :param name:        编码后的工具名
    :param description: 描述，供 LLM 判断何时调用
    :param parameters:  JSON Schema 形式的参数定义
    :param ref_id:      工具指向的业务主键。🔴 BIGINT，用数值承载。
                        - 插件 = ``plugin.id``：invoke 路径
                          ``/tools/{pluginId}/{toolCode}/invoke`` 的第一级就是它，
                          而工具名里只有 ``code``，**推不出 id**；
                        - 工作流 = ``workflow.id``：run 接口按 id 查，不按 code。
                        🔴 **两类工具都必须带**，缺了直接报错，不猜。
    """

    name: str
    description: Optional[str] = None
    parameters: Optional[Dict[str, Any]] = None
    ref_id: Optional[int] = Field(default=None, alias="refId")
    plugin_code: Optional[str] = Field(default=None, alias="pluginCode")
    workflow_version_no: Optional[int] = Field(default=None, alias="workflowVersionNo")

    model_config = {"populate_by_name": True, "extra": "allow"}


class AgentRuntimeContext(BaseModel):
    """对话上下文。Java 侧组装，Python 只读。

    :param agent_config: Agent 配置
    :param messages:     历史消息 + 本轮输入，按时间正序
    :param tools:        可用工具清单
    :param variables:    变量占位（当前时间、用户昵称等），供 prompt 模板引用
    :param conversation_id: 业务会话 ID（雪花，**数值型**）。与 traceId 是两个通道：
                       检索时本字段进 body 写 ``retrieve_trace.conversation_id``
                       （对账用），trace_id 走 HTTP 头（排查用）
    :param trace_id:     本次链路 id，**仅作日志兜底**，正常走 HTTP 头
    :param user_message_id: 本轮 user 消息 id（``message.id``，role=USER）。
                       **只做透传**：工具调用时放进回调请求体，让核心 F/C 能回填
                       ``plugin_invocation.message_id`` / ``workflow_run.message_id``。
                       Python 不解释、不落库——那是 Java 侧的表。
                       🔴 是 **user** 不是 assistant：工具流水要回答「哪一轮提问触发
                       了这次调用」，assistant 占位消息 id 出进程没有意义。
                       🔴 与 ``conversation_id`` 不是一回事：一次会话有多轮多条消息。

    🔴 **id 用 int 而不是 str**：Java 侧 ``conversation.id`` 是 BIGINT，
    与 :attr:`AgentConfig.agent_id` 保持同一种类型，避免「有的字段是数字、
    有的是字符串」的混用。⚠️ 但 Java 的 ``JacksonConfig`` 会把 Long 序列化成
    JSON 字符串（防 JS 大数精度丢失），所以**发过来的是 ``"179e32..."`` 这样的
    字符串**，靠 pydantic 的 lax 模式自动转成 int —— 这是既有行为。
    """

    agent_config: Optional[AgentConfig] = Field(default=None, alias="agentConfig")
    messages: List[AgentMessage] = Field(default_factory=list)
    tools: List[AgentTool] = Field(default_factory=list)
    variables: Dict[str, Any] = Field(default_factory=dict)
    conversation_id: Optional[int] = Field(default=None, alias="conversationId")
    trace_id: Optional[str] = Field(default=None, alias="traceId")
    user_message_id: Optional[int] = Field(default=None, alias="userMessageId")

    model_config = {"populate_by_name": True, "extra": "allow"}


class AgentRunRequest(BaseModel):
    """``POST /internal/agent/run`` 的请求体。

    :param context:         对话上下文
    :param tool_call_limit: 工具调用轮数上限，默认 3
    :param timeout_seconds: 执行超时秒数，默认 300
    """

    context: AgentRuntimeContext
    tool_call_limit: Optional[int] = Field(default=None, alias="toolCallLimit")
    timeout_seconds: Optional[int] = Field(default=None, alias="timeoutSeconds")

    model_config = {"populate_by_name": True, "extra": "allow"}

    def tool_call_limit_or_default(self) -> int:
        """工具调用轮数上限；null 或非正数时用默认 3。"""
        if self.tool_call_limit is None or self.tool_call_limit < 1:
            return TOOL_CALL_LIMIT_DEFAULT
        return self.tool_call_limit

    def timeout_seconds_or_default(self) -> int:
        """超时秒数；null 或非正数时用默认 300。"""
        if self.timeout_seconds is None or self.timeout_seconds < 1:
            return TIMEOUT_SECONDS_DEFAULT
        return self.timeout_seconds


class AgentStreamEvent(BaseModel):
    """一帧 NDJSON 事件。

    :param type: 事件类型，取 :class:`SseEventType` 常量之一
    :param data: 事件载荷
    """

    type: str
    data: Optional[Dict[str, Any]] = None

    model_config = {"populate_by_name": True, "extra": "allow"}

    def to_line(self) -> str:
        """转成一行 NDJSON 文本（**不含换行符**，由调用方拼 ``\\n``）。

        🔴 必须 ``ensure_ascii=False``：默认的 ASCII 转义会把中文变成
        ``\\uXXXX``，前端收到的是转义串，数据库里也会存成转义形式。
        """
        return json.dumps(
            {"type": self.type, "data": self.data or {}},
            ensure_ascii=False,
            separators=(",", ":"),
        )
