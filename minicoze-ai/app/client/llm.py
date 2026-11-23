"""调用大模型的客户端（OpenAI 兼容 / Anthropic Messages 双协议）。

🔴 **为什么 Python 直连而不是让 Java 转发**：
核心编排（ReAct 循环、工具调度）在 Python，若模型调用再绕回 Java，
就变成「Python → Java → 上游」的往返，Java 重新背上推理职责，
且流式要跨两次进程边界。故 Python 直连，Java 只负责业务数据与鉴权。

🔴 **连接信息按 Agent 动态下发，不读固定配置**：
``base_url`` / ``api_key`` / ``model_name`` / ``protocol`` 全部来自
``context.agent_config``（核心 E 装配、基础 D 解密后给出）——
不同 Agent 可以挂不同服务商（百炼 / DeepSeek / Kimi…），
用固定配置项就锁死成一家了。

———— 两套协议 ————
- ``openai``（默认）：``POST {baseUrl}/chat/completions``，鉴权 ``Authorization: Bearer``
- ``anthropic``：``POST {baseUrl}/v1/messages``，鉴权 ``x-api-key`` + ``anthropic-version``

两套协议的**请求结构与流式帧形状都不同**，差异全部收敛在
:mod:`app.client.protocols`，本模块只负责「发请求 + 逐帧产出 LlmDelta」。

———— 流式响应格式 ————
两种协议的 SSE 都是「``data: {json}`` 行 + 空行分隔」，但：
- OpenAI 结束是 ``data: [DONE]``
- Anthropic 结束是 ``{"type":"message_stop"}` 事件，**没有 [DONE]**

注意这与 Java↔Python 链路 B 的 NDJSON 是**两回事**：
链路 B 是 Java 解析本模块产出的 NDJSON；本模块是对**外部厂商**说话。

———— Function Calling ————
``tools`` 统一传 OpenAI 格式；anthropic 协议下由 protocols 转成
``{name, description, input_schema}``。流式下工具参数是**分片到达**的，
必须按 ``index`` 累积拼接。
"""

from __future__ import annotations

import json
import logging
from dataclasses import dataclass, field
from typing import Any, AsyncIterator, Dict, List, Optional

import httpx

from app.client import protocols
from app.core.config import settings
from app.core.http_pool import shared_client
from app.errors import (
    LLMError,
    LLMNotConfiguredError,
    LLMTimeoutError,
    upstream_error_code,
    upstream_error_message,
)

logger = logging.getLogger("minicoze-ai.client.llm")

__all__ = ["LlmClient", "LlmDelta", "ToolCallDelta", "LlmNotConfiguredError"]


@dataclass
class ToolCallDelta:
    """一次工具调用的累积结果（流式分片拼接后的完整形态）。

    :param id:        工具调用 id
    :param name:      工具名（可能分片到达，拼接后才是完整名）
    :param arguments: 参数 JSON 字符串（**分片到达，需累积**）
    :param index:     分片序号。🔴 流式下同一次调用的多帧靠它归并，
                      丢了它会把不同调用的分片混在一起
    """

    id: Optional[str] = None
    name: str = ""
    arguments: str = ""
    index: int = 0

    def parsed_arguments(self) -> Dict[str, Any]:
        """把参数 JSON 解析成 dict。

        🔴 **解析失败必须降级成空 dict，不能抛**：模型偶尔会输出
        截断的 JSON（流被中断、max_tokens 截断），此时把参数当空交给执行器，
        由执行器报「参数无效」，比整个对话崩掉好。
        """
        if not self.arguments or not self.arguments.strip():
            return {}
        try:
            parsed = json.loads(self.arguments)
        except (ValueError, TypeError) as exc:
            logger.warning("[llm] 工具参数 JSON 解析失败，降级为空参数 reason=%s", exc)
            return {}
        return parsed if isinstance(parsed, dict) else {}


@dataclass
class LlmDelta:
    """一次模型调用的流式输出块。

    :param content:   增量文本（可能是 None —— tool_calls 帧就没有文本）
    :param reasoning: 增量推理文本（推理模型专有字段）。
                       🔴 推理模型（DeepSeek-V4-Pro 等）的正式答案在
                       ``delta.content``，而 ``delta.reasoning_content``
                       是思考过程——两者**分开两个字段**，
                       不能把 reasoning 当 content 推给用户（那是思维链，不是答案）
    :param tool_calls: 本帧携带的工具调用分片
    :param finish_reason: 结束原因（仅最后一帧有）
    """

    content: Optional[str] = None
    reasoning: Optional[str] = None
    tool_calls: List[ToolCallDelta] = field(default_factory=list)
    finish_reason: Optional[str] = None
    usage: Optional[Dict[str, Any]] = None


class LlmClient:
    """OpenAI 兼容端点客户端（按 Agent 动态指定服务商）。

    刻意**不继承** :class:`~app.core.trace.TraceAsyncClient`：
    本客户端打的是外部厂商，外部不认识 ``X-Trace-Id``，
    带了也只是被忽略；而厂商侧响应头也不会回带 traceId，
    继承它只会让「响应侧读回比对」永远空转。

    ⚠️ 本客户端**不注入** ``X-Trace-Id``、**不带** ``X-Service-Token``：
    内部令牌是给 Java 内部通道用的，发给外部厂商等于泄露服务间凭据。
    """

    def __init__(self, *, base_url: Optional[str] = None,
                 api_key: Optional[str] = None,
                 timeout: Optional[float] = None,
                 protocol: Optional[str] = None) -> None:
        """🔴 ``base_url`` / ``api_key`` / ``protocol`` 来自 ``context.agent_config``，
        每次调用可能不同（不同 Agent 挂不同服务商），**不从配置项读**——
        配置项只留超时这类与服务商无关的参数。

        ``protocol`` 为空或未知值一律按 openai 处理：历史数据的 model_config
        没有该字段，判成未知再报错会让存量 Agent 全部不可用。
        """
        self._api_key = api_key
        self._base_url = (base_url or "").rstrip("/")
        self._timeout = timeout if timeout is not None else settings.llm_timeout_seconds
        self._protocol = protocols.resolve_protocol(protocol)

    def _ensure_configured(self) -> None:
        if not self._base_url:
            raise LLMNotConfiguredError(
                "模型服务地址未配置（Agent 配置缺 baseUrl），无法调用大模型",
                code=50000,
            )
        if not self._api_key:
            raise LLMNotConfiguredError(
                "模型 API Key 未配置（Agent 配置缺 apiKey），无法调用大模型",
                code=50000,
            )

    def _headers(self) -> Dict[str, str]:
        return protocols.headers(self._api_key or "", self._protocol)

    async def stream_chat(
        self,
        *,
        messages: List[Dict[str, Any]],
        model: Optional[str] = None,
        tools: Optional[List[Dict[str, Any]]] = None,
        temperature: Optional[float] = None,
        top_p: Optional[float] = None,
        max_tokens: Optional[int] = None,
    ) -> AsyncIterator[LlmDelta]:
        """发起一次流式对话，逐块 yield :class:`LlmDelta`。

        :param messages:    OpenAI 格式的消息列表。anthropic 协议下会由
                            :mod:`app.client.protocols` 转成 Anthropic 的块结构
        :param model:       模型标识（如 {@code qwen-plus}）。🔴 来自
                            ``context.agent_config.model_name``，不读配置项
        :param tools:       OpenAI 格式的函数定义列表；为空则不带 tools 参数
        :param temperature: 采样温度
        :param top_p:       核采样阈值。与 temperature 不同，**工具模式下照常生效**：
                            top_p 只截断概率分布尾部，不影响函数调用的确定性
        :param max_tokens:  单次生成上限
        :raises LLMNotConfiguredError: 未配置 baseUrl / apiKey
        :raises LLMTimeoutError:      请求超时
        :raises LLMError:             网络错误 / 非 2xx / 响应体异常
        """
        self._ensure_configured()

        if not model:
            raise LLMNotConfiguredError(
                "模型标识未配置（Agent 配置缺 modelName），无法调用大模型",
                code=50000,
            )

        # 协议无关的默认值在这里补齐，两套协议共用同一套兜底语义：
        # 未显式给 max_tokens 时用配置里的默认值（anthropic 下该字段必填）。
        effective_max_tokens = max_tokens
        if effective_max_tokens is None:
            effective_max_tokens = settings.llm_max_tokens or None
        effective_temperature = temperature
        if effective_temperature is None and not tools:
            effective_temperature = settings.llm_temperature

        payload = protocols.build_payload(
            model=model,
            messages=messages,
            tools=tools,
            temperature=effective_temperature,
            top_p=top_p,
            max_tokens=effective_max_tokens,
            protocol=self._protocol,
        )
        url = protocols.chat_url(self._base_url, self._protocol)

        # 🔴 用进程级共享客户端，不要每次 httpx.AsyncClient(...)。
        #    每建一个客户端 = 一次全新的 TCP + TLS 握手（本机实测 60-70ms），
        #    多轮工具调用会叠加成 100-200ms 的纯等待。共享池按 host 复用连接。
        #    这里用 client.stream() 而不是 async with client：
        #    客户端是别人的生命周期，关掉它会让并发中的其他对话连带失败。
        client = shared_client()
        try:
            async with client.stream(
                "POST", url, json=payload, headers=self._headers()
            ) as response:
                if response.status_code >= 400:
                    body = await response.aread()
                    text = body[:300].decode("utf-8", "replace")
                    # 状态码决定业务码与文案：401/403/429/402 都是**用户自己
                    # 能解决**的问题（Key 配错、欠费、被限流），全塞进 50000
                    # 「服务内部错误」会把人引向错误方向。
                    # 上游原文放 detail —— 那一坨含厂商 request_id，
                    # 排障和找厂商对账都要靠它，但不能直接打进聊天气泡。
                    raise LLMError(
                        upstream_error_message(response.status_code),
                        code=upstream_error_code(response.status_code),
                        detail={
                            "httpStatus": response.status_code,
                            "upstreamBody": text,
                        },
                    )
                async for delta in self._parse_sse(response):
                    yield delta
        except httpx.TimeoutException as exc:
            raise LLMTimeoutError(f"调用大模型超时: {exc}") from exc
        except httpx.HTTPError as exc:
            raise LLMError(f"调用大模型失败: {exc}") from exc

    async def _parse_sse(self, response: httpx.Response) -> AsyncIterator[LlmDelta]:
        """解析厂商的 SSE 文本流。

        ⚠️ **单行解析失败必须跳过而不是中断整条流**：厂商偶尔会插入
        空行或注释行（``: keep-alive``），一条脏行不该让整轮对话失败。

        两套协议的帧形状不同，差异全部收敛在 :func:`protocols.parse_frame`：
        - OpenAI 是单行 ``data: {...}``，结束标记 ``data: [DONE]``
        - Anthropic 是 ``event:`` + ``data:`` 两行，结束标记 ``message_stop`` 事件，
          **没有 [DONE]**（实测 2026-11-17 确认）
        """
        async for raw_line in response.aiter_lines():
            line = raw_line.strip()
            if not line:
                continue
            if not line.startswith("data:"):
                # 非 data 行（event: / 注释 / 心跳）直接跳过。
                # 帧类型从 data 里的 type 字段取，不依赖 event: 行。
                continue
            payload = line[len("data:"):].strip()

            if payload == "[DONE]":
                return
            try:
                chunk = json.loads(payload)
            except ValueError as exc:
                logger.warning("[llm] SSE 行解析失败已跳过 reason=%s", exc)
                continue

            if not isinstance(chunk, dict):
                continue
            if chunk.get("error"):
                raise LLMError(f"大模型返回错误: {chunk.get('error')}")

            if protocols.is_stream_end(payload, chunk, self._protocol):
                return

            kind, value = protocols.parse_frame(chunk, self._protocol)
            if kind is None:
                continue

            if kind == "content":
                yield LlmDelta(content=value)
            elif kind == "reasoning":
                yield LlmDelta(reasoning=value)
            elif kind == "tool_call":
                yield LlmDelta(tool_calls=self._to_tool_call_deltas(value))
            elif kind == "finish":
                yield LlmDelta(
                    finish_reason=value,
                    usage=protocols.normalize_usage(chunk.get("usage"), self._protocol),
                )
            elif kind == "usage":
                yield LlmDelta(usage=protocols.normalize_usage(value, self._protocol))

    @staticmethod
    def _to_tool_call_deltas(raw: Any) -> List[ToolCallDelta]:
        """把协议层的工具调用分片转成 :class:`ToolCallDelta`。

        🔴 **必须保留 index**：流式下同一个工具调用的 id/name/arguments
        会分多帧到达，每帧只带一部分。没有 index 就无法判断哪些分片属于同一次调用，
        会拼出乱七八糟的参数。

        OpenAI 的分片是 ``{id, function:{name, arguments}, index}``（已归一成
        ``{id, name, arguments, index}`` 由 protocols 完成）；
        Anthropic 的 ``input_json_delta`` 只有参数分片，id/name 来自前面的
        ``content_block_start``，所以这里允许 None。
        """
        if not raw:
            return []
        result: List[ToolCallDelta] = []
        for item in raw:
            if not isinstance(item, dict):
                continue
            result.append(
                ToolCallDelta(
                    id=item.get("id"),
                    name=item.get("name") or "",
                    arguments=item.get("arguments") or "",
                    index=item.get("index") if isinstance(item.get("index"), int) else 0,
                )
            )
        return result

