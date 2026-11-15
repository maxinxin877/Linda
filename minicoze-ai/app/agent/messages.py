"""ReAct 消息回灌：把「助手要调工具」「工具返回了什么」拼回 messages。

从 ``runtime.py`` 拆出来。这里全是纯函数，不读写任何实例状态 ——
拆出来的直接好处是可以在测试里直接调，不必先造一个 AgentRuntime。

🔴 为什么回灌格式必须这么苛刻：OpenAI 兼容接口对 tool 消息的结构校验很严，
少一个字段、把 content 给成 dict、tool_call_id 对不上，都会被拒或让模型
进入「工具结果与我发起的调用不匹配」的错乱状态。
"""

from __future__ import annotations

import json
from typing import Any, Dict, List

from app.client.llm import ToolCallDelta


def merge_tool_calls(
    existing: List[ToolCallDelta], incoming: List[ToolCallDelta]
) -> List[ToolCallDelta]:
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


def assistant_tool_call_message(
    tool_calls: List[ToolCallDelta], text: str
) -> Dict[str, Any]:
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


def tool_result_message(call: ToolCallDelta, output: Any) -> Dict[str, Any]:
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
