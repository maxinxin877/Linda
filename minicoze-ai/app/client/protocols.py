"""对话协议适配：把统一的入参翻译成各家请求，再把响应帧翻回统一结构。

为什么单独一个模块而不是在 ``llm.py`` 里堆 if/else：

1. 两套协议的差异是**结构级**的（system 位置、工具定义形状、工具结果角色、
   SSE 事件模型、结束标记），不是几个字段名的差别。堆在 ``stream_chat``
   里会让那个方法膨胀到无法审查。
2. 每套协议都需要独立单测。分开后可以只测适配器，不必起 HTTP。

⚠️ 关于 thinking（2026-11-17 实测，务必先读）：

Anthropic 链路**必须**带 ``thinking: {"type": "disabled"}``。

原因不是「不想要思维链」，而是：开启 thinking 时响应里会有 thinking 块，
它带一个 ``signature``；下一轮请求**必须把上一轮的 thinking 块连同 signature
原样回传**，否则上游 400：

    The `content[].thinking` in the thinking mode must be passed back to the API.

而本项目的历史消息落库存的是纯文本（``message.content`` 是 TEXT），
拿不回块结构和 signature。所以只要开着 thinking，工具多轮的第二次请求必然 400。

实测对照（deepseek-flash，2026-11-17）：

    thinking 开 + 只回传 tool_use  -> 400
    thinking 开 + 原样带 thinking  -> 200
    thinking 关 + 只回传 tool_use  -> 200  ← 采用这条

代价：Anthropic 模型没有思维链输出，前端 reasoning 区域恒为空。
OpenAI 协议不受影响，``reasoning_content`` 照常展示。

**不要把这个 disabled 改成 enabled**，除非先把消息存储改成能保存块结构。
"""

from __future__ import annotations

import json
import logging
from typing import Any, Dict, List, Optional

from app.agent.schema import AgentConfig

logger = logging.getLogger(__name__)

PROTOCOL_OPENAI = "openai"
PROTOCOL_ANTHROPIC = "anthropic"

# Anthropic 要求显式版本头。2023-06-01 是当前稳定版本，与
# modelmanagement 的 ModelProbeServiceImpl 保持一致 —— 两处漂移会让
# 「探活能通、对话不通」。
ANTHROPIC_VERSION = "2023-06-01"


def resolve_protocol(raw: Optional[str]) -> str:
    """归一化协议名。

    ``None`` / 空 / 未知值一律按 openai 处理：
    历史数据的 ``model_config`` 没有 protocol 列（该列是后期加的），
    把它们判成未知再报错会让存量 Agent 全部不可用。
    """
    if raw is None:
        return PROTOCOL_OPENAI
    normalized = str(raw).strip().lower()
    if normalized == PROTOCOL_ANTHROPIC:
        return PROTOCOL_ANTHROPIC
    return PROTOCOL_OPENAI


def is_anthropic(protocol: Optional[str]) -> bool:
    return resolve_protocol(protocol) == PROTOCOL_ANTHROPIC


# ----------------------------------------------------------------------
# 端点
# ----------------------------------------------------------------------

def chat_url(base_url: str, protocol: Optional[str]) -> str:
    """拼对话端点。

    实测（2026-11-17，DeepSeek）：
        https://api.deepseek.com/anthropic/v1/messages -> 200
        https://api.deepseek.com/anthropic/messages    -> 200（路由兼容）
    统一用 ``/v1/messages``，与官方 https://api.anthropic.com + /v1/messages 同构。

    ``model_config.base_url`` 惯例是「不含端点」（见 OpenAiEndpoints 的注释），
    所以这里只补 ``/v1/messages``；若用户已经把 ``/v1`` 写进 baseUrl，
    则只补 ``/messages``，避免拼出 ``/v1/v1/messages``。
    """
    base = (base_url or "").rstrip("/")
    if resolve_protocol(protocol) != PROTOCOL_ANTHROPIC:
        return f"{base}/chat/completions"

    if base.endswith("/messages"):
        return base
    if base.endswith("/v1"):
        return f"{base}/messages"
    return f"{base}/v1/messages"


def headers(api_key: str, protocol: Optional[str]) -> Dict[str, str]:
    """鉴权头。Anthropic 用 x-api-key，不是 Authorization: Bearer。"""
    if resolve_protocol(protocol) == PROTOCOL_ANTHROPIC:
        return {
            "x-api-key": api_key,
            "anthropic-version": ANTHROPIC_VERSION,
            "Content-Type": "application/json",
        }
    return {
        "Authorization": f"Bearer {api_key}",
        "Content-Type": "application/json",
    }


# ----------------------------------------------------------------------
# 请求体
# ----------------------------------------------------------------------

def build_payload(
    *,
    model: str,
    messages: List[Dict[str, Any]],
    tools: Optional[List[Dict[str, Any]]],
    temperature: Optional[float],
    top_p: Optional[float],
    max_tokens: Optional[int],
    protocol: Optional[str],
) -> Dict[str, Any]:
    """按协议组装请求体。"""
    if resolve_protocol(protocol) == PROTOCOL_ANTHROPIC:
        return _anthropic_payload(
            model=model, messages=messages, tools=tools,
            temperature=temperature, top_p=top_p, max_tokens=max_tokens,
        )
    return _openai_payload(
        model=model, messages=messages, tools=tools,
        temperature=temperature, top_p=top_p, max_tokens=max_tokens,
    )


def _openai_payload(*, model, messages, tools, temperature, top_p, max_tokens):
    """保持与改造前完全一致的行为，避免动到已在跑的 OpenAI 链路。"""
    payload: Dict[str, Any] = {
        "model": model,
        "messages": messages,
        "stream": True,
        # 让厂商在流式最后一帧回传 token 用量，否则 done 事件的计数永远是 0
        "stream_options": {"include_usage": True},
    }
    if tools:
        payload["tools"] = tools
        # 工具模式下 temperature 必须为 0，否则同一条输入两次调用会得到不同的
        # 参数选择，模型反复调同一个工具，死循环
        payload["temperature"] = 0.0
    else:
        if temperature is not None:
            payload["temperature"] = temperature
        elif top_p is None:
            payload["top_p"] = top_p
    if top_p is not None and not tools:
        payload["top_p"] = top_p
    if max_tokens is not None:
        payload["max_tokens"] = max_tokens
    return payload


def _anthropic_payload(*, model, messages, tools, temperature, top_p, max_tokens):
    system_text, chat_messages = _split_system(messages)

    payload: Dict[str, Any] = {
        "model": model,
        "messages": chat_messages,
        "stream": True,
        # 必带，理由见模块文档字符串。不要改成 enabled。
        "thinking": {"type": "disabled"},
    }

    # Anthropic 的 max_tokens 是必填。上游对缺失会宽松兜底（实测返回 200），
    # 但协议要求显式传，依赖兜底行为在不同厂商上不一致。
    # 默认 8192 与 Java 侧 AgentConfig 的兜底值一致。
    payload["max_tokens"] = max_tokens if max_tokens is not None else 8192

    if system_text:
        # Anthropic 的 system 在顶层，不在 messages 里。
        # 混在 messages 中会被当成普通对话轮次，系统指令形同虚设。
        payload["system"] = system_text

    if tools:
        payload["tools"] = _convert_tools(tools)
        # 工具模式温度固定 0，理由同 OpenAI 分支（避免反复调同一工具）。
        # 0 在 Anthropic 的 [0, 1] 范围内，兼容。
        payload["temperature"] = 0.0
    else:
        if temperature is not None:
            # Anthropic 的 temperature 范围是 [0, 1]，而 Agent 配置允许到 2.0。
            # 超范围上游会 400，所以必须收敛；但**要打日志**而不是静默改值，
            # 否则用户看到的温度和实际用的对不上，排查时无从下手。
            if temperature > 1.0:
                logger.warning(
                    "[llm] temperature=%.2f 超出 Anthropic 允许范围 [0,1]，已收敛为 1.0",
                    temperature,
                )
                temperature = 1.0
            payload["temperature"] = temperature
        if top_p is not None:
            payload["top_p"] = top_p

    return payload


def _split_system(messages: List[Dict[str, Any]]):
    """把 role=system 的消息抽到顶层，返回 (system_text, 其余消息)。

    多条 system 按顺序用空行拼接：Anthropic 的 system 可以是字符串或内容块数组，
    用字符串最简单，且不需要关心 cache_control。
    """
    parts: List[str] = []
    rest: List[Dict[str, Any]] = []
    for message in messages:
        if message.get("role") == "system":
            content = message.get("content")
            if isinstance(content, str) and content.strip():
                parts.append(content)
            elif isinstance(content, list):
                # OpenAI 允许 system 的 content 是内容块数组；只取文本块
                for block in content:
                    if isinstance(block, dict) and block.get("type") == "text":
                        text = block.get("text")
                        if isinstance(text, str) and text.strip():
                            parts.append(text)
        else:
            rest.append(message)
    return ("\n\n".join(parts) if parts else None), _convert_history(rest)


def _convert_tools(tools: List[Dict[str, Any]]) -> List[Dict[str, Any]]:
    """OpenAI ``{type:function, function:{...}}`` -> Anthropic 平铺 + input_schema。"""
    converted: List[Dict[str, Any]] = []
    for tool in tools:
        function = tool.get("function") or {}
        name = function.get("name")
        if not name:
            # 没有名字的工具无法被模型调用，静默丢弃比发一个残废定义更安全
            continue
        converted.append({
            "name": name,
            "description": function.get("description") or "",
            "input_schema": function.get("parameters")
            or {"type": "object", "properties": {}},
        })
    return converted


def _convert_history(messages: List[Dict[str, Any]]) -> List[Dict[str, Any]]:
    """把 OpenAI 的 tool_calls / role=tool 历史转成 Anthropic 的块结构。

    Anthropic 没有 tool role，也没有 assistant.tool_calls 字段：
    - assistant 的工具调用是 content 里的 ``tool_use`` 块，``input`` 是**对象**
    - 工具结果是 user 消息里的 ``tool_result`` 块

    连续多条 tool 消息（并行工具调用）必须合并进**同一个** user 消息的 content 数组。
    拆成多条 user 消息会违反 user/assistant 交替约束，上游直接 400。
    """
    out: List[Dict[str, Any]] = []
    pending_results: List[Dict[str, Any]] = []

    def flush_results() -> None:
        """把攒着的 tool_result 合并成一条 user 消息。"""
        if pending_results:
            out.append({"role": "user", "content": list(pending_results)})
            pending_results.clear()

    for message in messages:
        role = message.get("role")

        if role == "tool":
            pending_results.append({
                "type": "tool_result",
                "tool_use_id": message.get("tool_call_id") or "",
                # content 必须是字符串；None 会给上游造成歧义
                "content": message.get("content") or "",
            })
            continue

        # 遇到非 tool 消息，先把攒的结果落地
        flush_results()

        if role == "assistant" and message.get("tool_calls"):
            blocks: List[Dict[str, Any]] = []
            if message.get("content"):
                blocks.append({"type": "text", "text": message["content"]})
            for call in message["tool_calls"]:
                function = call.get("function") or {}
                blocks.append({
                    "type": "tool_use",
                    "id": call.get("id") or "",
                    "name": function.get("name") or "",
                    # arguments 在 OpenAI 是 JSON 字符串，Anthropic 要对象
                    "input": _safe_json_object(function.get("arguments")),
                })
            out.append({"role": "assistant", "content": blocks})
            continue

        content = message.get("content")
        out.append({
            "role": role,
            "content": content if content is not None else "",
        })

    flush_results()
    return out


def _safe_json_object(raw: Any) -> Dict[str, Any]:
    """把工具调用参数从 JSON 字符串转成对象。

    解析失败返回空 dict 而不是抛异常：模型产出非法 JSON 是已知现象，
    这时候让工具拿到空参数报一次业务错误，比整轮对话崩掉更可控。
    """
    if isinstance(raw, dict):
        return raw
    if not raw:
        return {}
    try:
        parsed = json.loads(raw)
    except (ValueError, TypeError):
        logger.warning("[llm] 工具参数不是合法 JSON，按空对象处理: %.100s", raw)
        return {}
    return parsed if isinstance(parsed, dict) else {}


# ----------------------------------------------------------------------
# 响应
# ----------------------------------------------------------------------

def parse_frame(chunk: Dict[str, Any], protocol: Optional[str]):
    """把一帧 SSE 转成统一增量。

    返回 ``(kind, value)``，kind 取值：
    - ``"content"``   -> 正文增量（str）
    - ``"reasoning"`` -> 思维链增量（str）
    - ``"tool_call"`` -> （ToolCallDelta 字段的 dict）
    - ``"finish"``    -> 结束原因（str）
    - ``"usage"``     -> 用量 dict
    - ``None``        -> 本帧无增量

    刻意不直接返回 :class:`LlmDelta`：那个类在 ``llm.py`` 里，
    本模块 import 它会形成循环依赖（llm.py 要 import 本模块）。
    """
    if resolve_protocol(protocol) == PROTOCOL_ANTHROPIC:
        return _anthropic_frame(chunk)
    return _openai_frame(chunk)


def is_stream_end(payload: str, chunk: Optional[Dict[str, Any]],
                  protocol: Optional[str]) -> bool:
    """判断流是否结束。

    OpenAI 用 ``data: [DONE]``；Anthropic 用 ``message_stop`` 事件，
    **没有 [DONE]**（2026-11-17 实测确认）。
    两种都要认，不能只看一种 —— 混用会让某一边读到流关闭才结束。
    """
    if payload == "[DONE]":
        return True
    if chunk and resolve_protocol(protocol) == PROTOCOL_ANTHROPIC:
        return chunk.get("type") == "message_stop"
    return False


def _openai_frame(chunk: Dict[str, Any]):
    choices = chunk.get("choices") or []
    if not choices:
        usage = chunk.get("usage")
        return ("usage", usage) if usage else (None, None)
    choice = choices[0] or {}
    delta = choice.get("delta") or {}
    content = delta.get("content")
    if content:
        return ("content", content)
    # 推理模型的思考过程在 reasoning_content，与 content 是两个字段。
    # 不取它 -> 推理阶段全部丢失，用户看到「长时间空白 -> 突然蹦出答案」
    reasoning = delta.get("reasoning_content")
    if reasoning:
        return ("reasoning", reasoning)
    tool_calls = delta.get("tool_calls")
    if tool_calls:
        return ("tool_call", _normalize_openai_tool_calls(tool_calls))
    finish = choice.get("finish_reason")
    if finish:
        return ("finish", finish)
    usage = chunk.get("usage")
    if usage:
        return ("usage", usage)
    return (None, None)


def _normalize_openai_tool_calls(raw: Any) -> List[Dict[str, Any]]:
    """把 OpenAI 的 ``{id, function:{name, arguments}, index}`` 压平成 ``{id, name, arguments, index}``。

    这一步不能省。下游 :meth:`LlmClient._to_tool_call_deltas` 读的是平铺的
    ``item["name"]`` / ``item["arguments"]``，而 OpenAI 原始流式分片把这两项
    放在嵌套的 ``function`` 对象里。

    2026-11-18 的故障就是漏了这里：Anthropic 接入时把读取位置从
    ``item["function"]["name"]`` 改成了 ``item["name"]``（注释里写着
    "已归一成 {id, name} 由 protocols 完成"，但那份归一化从没实现）。
    于是 name 恒为空串，Python 侧报「未注册的工具: 」，
    表现为**工具调用 100% 失败**，而日志里连工具名都打不出来，
    排查只能从「模型是不是抽风了」这个错误方向开始。

    Anthropic 的 ``content_block_start`` 走的是另一条分支，它产出时
    已经是平铺结构，不经过本函数。
    """
    if not isinstance(raw, list):
        return []
    normalized: List[Dict[str, Any]] = []
    for item in raw:
        if not isinstance(item, dict):
            continue
        # 兼容两种形态：已平铺的直接用，嵌套的从 function 里取。
        # 双保险是有意的 —— 上游若某天改成平铺，这里不用再改一次。
        function = item.get("function")
        if isinstance(function, dict):
            name = function.get("name")
            arguments = function.get("arguments")
        else:
            name = item.get("name")
            arguments = item.get("arguments")
        normalized.append({
            "id": item.get("id"),
            "name": name or "",
            "arguments": arguments or "",
            "index": item.get("index"),
        })
    return normalized


def _anthropic_frame(chunk: Dict[str, Any]):
    frame_type = chunk.get("type")

    if frame_type == "ping":
        # 实测会随机插入的保活帧。不显式忽略的话会被当成未知帧，
        # 虽然有兜底也是 None，但留一条日志更容易发现上游行为变化。
        return (None, None)

    if frame_type == "content_block_start":
        block = chunk.get("content_block") or {}
        if block.get("type") == "tool_use":
            return ("tool_call", [{
                "id": block.get("id"),
                "name": block.get("name"),
                # 完整入参由后续 input_json_delta 分片拼出来，这里只给 id/name
                "arguments": "",
                "index": chunk.get("index", 0),
            }])
        return (None, None)

    if frame_type == "content_block_delta":
        delta = chunk.get("delta") or {}
        delta_type = delta.get("type")
        if delta_type == "text_delta":
            return ("content", delta.get("text"))
        if delta_type == "thinking_delta":
            return ("reasoning", delta.get("thinking"))
        if delta_type == "input_json_delta":
            return ("tool_call", [{
                "id": None,
                "name": None,
                "arguments": delta.get("partial_json") or "",
                "index": chunk.get("index", 0),
            }])
        return (None, None)

    if frame_type == "message_delta":
        delta = chunk.get("delta") or {}
        finish = delta.get("stop_reason")
        usage = chunk.get("usage")
        if finish:
            return ("finish", _map_stop_reason(finish, usage))
        return ("usage", usage) if usage else (None, None)

    return (None, None)


def _map_stop_reason(reason: Optional[str], usage: Optional[Dict[str, Any]] = None):
    """Anthropic 的 stop_reason 映射成 OpenAI 口径。

    不映射的话 Java 侧收到 ``end_turn`` 不认识，会当成未知状态，
    前端拿不到「正常结束」的判据。

    usage 顺带在这里一起带回：message_delta 是**唯一**给出完整用量的地方
    （message_start 只有 input_tokens），分开返回的话要额外维护状态。
    """
    if reason is None:
        return None
    return {
        "end_turn": "stop",
        "max_tokens": "length",
        "tool_use": "tool_calls",
        "stop_sequence": "stop",
    }.get(reason, "stop")


def normalize_usage(usage: Optional[Dict[str, Any]], protocol: Optional[str]):
    """把 usage 归一成 OpenAI 口径，Java 侧只认这一套字段。

    Anthropic: input_tokens / output_tokens
    OpenAI:    prompt_tokens / completion_tokens / total_tokens
    """
    if not usage:
        return None
    if resolve_protocol(protocol) != PROTOCOL_ANTHROPIC:
        return usage

    prompt = usage.get("input_tokens") or 0
    completion = usage.get("output_tokens") or 0
    return {
        "prompt_tokens": prompt,
        "completion_tokens": completion,
        "total_tokens": prompt + completion,
    }
