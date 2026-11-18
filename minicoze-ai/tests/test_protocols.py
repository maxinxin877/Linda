"""Anthropic 协议适配的单元测试。

测的是 :mod:`app.client.protocols` 的纯函数，不起 HTTP。

值的来源是 2026-11-17 用真实 DeepSeek Anthropic 端点实测得到的帧形状，
不是照文档抄的 —— 文档里没有的 ``ping`` 插入、
"thinking 必须原样回传" 都是实测才暴露的。
"""

from __future__ import annotations

from app.client import protocols


# ----------------------------------------------------------------------
# 端点与鉴权
# ----------------------------------------------------------------------

def test_chat_url_openai_adds_chat_completions():
    assert protocols.chat_url("https://api.deepseek.com/v1", "openai") == (
        "https://api.deepseek.com/v1/chat/completions"
    )


def test_chat_url_anthropic_adds_v1_messages():
    """实测：baseUrl 配到 /anthropic 这层，拼 /v1/messages 返回 200。"""
    assert protocols.chat_url("https://api.deepseek.com/anthropic", "anthropic") == (
        "https://api.deepseek.com/anthropic/v1/messages"
    )


def test_chat_url_anthropic_does_not_double_v1():
    """用户若把 /v1 写进 baseUrl，不能再拼一次（否则 /v1/v1/messages）。"""
    assert protocols.chat_url("https://api.anthropic.com/v1", "anthropic") == (
        "https://api.anthropic.com/v1/messages"
    )


def test_chat_url_anthropic_tolerates_full_endpoint():
    assert protocols.chat_url("https://x.com/v1/messages", "anthropic") == (
        "https://x.com/v1/messages"
    )


def test_headers_anthropic_uses_x_api_key_not_bearer():
    """实测确认：Anthropic 用 x-api-key，用 Bearer 会 401。"""
    h = protocols.headers("sk-abc", "anthropic")
    assert h["x-api-key"] == "sk-abc"
    assert h["anthropic-version"] == protocols.ANTHROPIC_VERSION
    assert "Authorization" not in h


def test_headers_openai_uses_bearer():
    h = protocols.headers("sk-abc", "openai")
    assert h["Authorization"] == "Bearer sk-abc"
    assert "x-api-key" not in h


def test_unknown_protocol_falls_back_to_openai():
    """历史数据没有 protocol 字段，不能因此报错。"""
    assert protocols.resolve_protocol(None) == "openai"
    assert protocols.resolve_protocol("") == "openai"
    assert protocols.resolve_protocol("whatever") == "openai"


# ----------------------------------------------------------------------
# 请求体
# ----------------------------------------------------------------------

def test_anthropic_payload_moves_system_to_top_level():
    """Anthropic 的 system 在顶层；混在 messages 里系统指令会失效。"""
    payload = protocols.build_payload(
        model="m",
        messages=[
            {"role": "system", "content": "你是助手"},
            {"role": "user", "content": "你好"},
        ],
        tools=None, temperature=0.5, top_p=None, max_tokens=100, protocol="anthropic",
    )
    assert payload["system"] == "你是助手"
    assert all(m["role"] != "system" for m in payload["messages"])
    assert payload["messages"] == [{"role": "user", "content": "你好"}]


def test_anthropic_payload_max_tokens_is_mandatory():
    """协议要求必填。实测上游对缺失宽松（200），但不能依赖兜底。"""
    payload = protocols.build_payload(
        model="m", messages=[{"role": "user", "content": "hi"}], tools=None,
        temperature=None, top_p=None, max_tokens=None, protocol="anthropic",
    )
    assert payload["max_tokens"] == 8192


def test_anthropic_payload_disables_thinking():
    """关键约束：thinking 开着会让工具多轮 400（签名回传问题）。"""
    payload = protocols.build_payload(
        model="m", messages=[{"role": "user", "content": "hi"}], tools=None,
        temperature=None, top_p=None, max_tokens=10, protocol="anthropic",
    )
    assert payload["thinking"] == {"type": "disabled"}


def test_anthropic_temperature_clamped_to_one():
    """Agent 配置允许 2.0，Anthropic 只收 [0,1]。超范围上游 400。"""
    payload = protocols.build_payload(
        model="m", messages=[{"role": "user", "content": "hi"}], tools=None,
        temperature=1.8, top_p=None, max_tokens=10, protocol="anthropic",
    )
    assert payload["temperature"] == 1.0


def test_anthropic_tools_use_input_schema():
    """OpenAI 的 function.parameters -> Anthropic 的 input_schema（平铺）。"""
    payload = protocols.build_payload(
        model="m",
        messages=[{"role": "user", "content": "hi"}],
        tools=[{
            "type": "function",
            "function": {
                "name": "get_weather",
                "description": "查天气",
                "parameters": {"type": "object", "properties": {"city": {"type": "string"}}},
            },
        }],
        temperature=None, top_p=None, max_tokens=10, protocol="anthropic",
    )
    tool = payload["tools"][0]
    assert tool["name"] == "get_weather"
    assert "input_schema" in tool
    assert "function" not in tool
    # 工具模式温度固定 0（避免反复调同一工具）
    assert payload["temperature"] == 0.0


def test_openai_payload_unchanged():
    """对照用例：OpenAI 路径的请求体必须与改造前一致。"""
    payload = protocols.build_payload(
        model="m", messages=[{"role": "user", "content": "hi"}], tools=None,
        temperature=0.7, top_p=None, max_tokens=100, protocol="openai",
    )
    assert payload["stream"] is True
    assert payload["stream_options"] == {"include_usage": True}
    assert payload["temperature"] == 0.7
    assert "thinking" not in payload
    assert "tools" not in payload


# ----------------------------------------------------------------------
# 历史转换
# ----------------------------------------------------------------------

def test_tool_history_converted_to_blocks():
    """OpenAI 的 tool role 在 Anthropic 下必须变 user + tool_result 块。"""
    _, messages = protocols._split_system([
        {"role": "user", "content": "北京天气"},
        {
            "role": "assistant",
            "tool_calls": [{
                "id": "call_1",
                "function": {"name": "get_weather", "arguments": '{"city":"北京"}'},
            }],
        },
        {"role": "tool", "tool_call_id": "call_1", "content": "晴，25度"},
    ])

    assert messages[1]["role"] == "assistant"
    assert messages[1]["content"][0]["type"] == "tool_use"
    # OpenAI 的 arguments 是字符串，Anthropic 要对象
    assert messages[1]["content"][0]["input"] == {"city": "北京"}

    assert messages[2]["role"] == "user"
    assert messages[2]["content"][0]["type"] == "tool_result"
    assert messages[2]["content"][0]["tool_use_id"] == "call_1"


def test_parallel_tool_results_merged_into_one_user_message():
    """并行工具调用的多条 tool 消息必须合并进同一条 user 消息。

    拆成多条 user 会违反 user/assistant 交替约束，上游直接 400。
    """
    _, messages = protocols._split_system([
        {"role": "user", "content": "查两个城市"},
        {"role": "tool", "tool_call_id": "c1", "content": "北京晴"},
        {"role": "tool", "tool_call_id": "c2", "content": "上海雨"},
    ])
    user_msgs = [m for m in messages if m["role"] == "user"]
    assert len(user_msgs) == 2          # 原始提问 + 合并后的结果
    results = user_msgs[1]["content"]
    assert len(results) == 2
    assert [r["tool_use_id"] for r in results] == ["c1", "c2"]


def test_invalid_tool_arguments_degrade_to_empty_object():
    """模型可能产出非法 JSON，不能因此让整轮对话崩掉。"""
    _, messages = protocols._split_system([
        {"role": "assistant", "tool_calls": [
            {"id": "c1", "function": {"name": "f", "arguments": "not-json"}}]},
    ])
    assert messages[0]["content"][0]["input"] == {}


# ----------------------------------------------------------------------
# 流式帧解析
# ----------------------------------------------------------------------

def test_anthropic_text_delta():
    kind, value = protocols.parse_frame(
        {"type": "content_block_delta", "index": 1,
         "delta": {"type": "text_delta", "text": "你好"}},
        "anthropic",
    )
    assert kind == "content"
    assert value == "你好"


def test_anthropic_thinking_goes_to_reasoning_not_content():
    """思维链与正文必须分开，混在一起会把推理过程当答案显示。"""
    kind, value = protocols.parse_frame(
        {"type": "content_block_delta", "index": 0,
         "delta": {"type": "thinking_delta", "thinking": "让我想想"}},
        "anthropic",
    )
    assert kind == "reasoning"
    assert value == "让我想想"


def test_anthropic_ping_is_ignored():
    """实测会随机插入 ping 帧，不忽略会成为未知帧。"""
    kind, _ = protocols.parse_frame({"type": "ping"}, "anthropic")
    assert kind is None


def test_anthropic_tool_use_start_and_partial_json():
    kind, value = protocols.parse_frame(
        {"type": "content_block_start", "index": 2,
         "content_block": {"type": "tool_use", "id": "toolu_1", "name": "get_weather"}},
        "anthropic",
    )
    assert kind == "tool_call"
    assert value[0]["id"] == "toolu_1"
    assert value[0]["name"] == "get_weather"

    kind2, value2 = protocols.parse_frame(
        {"type": "content_block_delta", "index": 2,
         "delta": {"type": "input_json_delta", "partial_json": '{"city":'}},
        "anthropic",
    )
    assert kind2 == "tool_call"
    assert value2[0]["arguments"] == '{"city":'
    # 分片必须带 index，否则拼不回同一次调用
    assert value2[0]["index"] == 2


def test_anthropic_stop_reason_mapped_to_openai():
    """Java 侧只认 OpenAI 口径，end_turn 不映射会变成未知状态。"""
    _, value = protocols.parse_frame(
        {"type": "message_delta", "delta": {"stop_reason": "end_turn"},
         "usage": {"input_tokens": 10, "output_tokens": 5}},
        "anthropic",
    )
    assert value == "stop"

    _, v2 = protocols.parse_frame(
        {"type": "message_delta", "delta": {"stop_reason": "max_tokens"}}, "anthropic")
    assert v2 == "length"


def test_anthropic_stream_end_uses_message_stop_not_done():
    """实测确认 Anthropic 没有 [DONE]，靠 message_stop 结束。

    但 [DONE] 是两套协议通用的约定，两条路径都认它 —— 万一某个
    Anthropic 兼容实现也发了 [DONE]（网关中间层很常见），认它比不认安全：
    不认的话会一直读到连接关闭才发现结束。
    """
    assert protocols.is_stream_end(
        '{"type":"message_stop"}', {"type": "message_stop"}, "anthropic") is True
    assert protocols.is_stream_end("[DONE]", None, "openai") is True
    # 对照：普通数据帧不能被误判成结束，否则流会提前中断
    assert protocols.is_stream_end(
        '{"type":"content_block_delta"}',
        {"type": "content_block_delta"}, "anthropic") is False


def test_openai_frame_unchanged():
    """对照用例：OpenAI 帧解析必须与改造前一致。"""
    kind, value = protocols.parse_frame(
        {"choices": [{"delta": {"content": "hi"}}]}, "openai")
    assert kind == "content" and value == "hi"

    kind2, value2 = protocols.parse_frame(
        {"choices": [{"delta": {"reasoning_content": "想一想"}}]}, "openai")
    assert kind2 == "reasoning" and value2 == "想一想"


# ----------------------------------------------------------------------
# OpenAI 工具调用分片：嵌套 → 平铺
#
# 这一组是 2026-11-18 故障的回归测试。故障原因：5a68724（Anthropic 接入）
# 把 llm.py 里读 name/arguments 的位置从 item["function"]["name"] 改成了
# item["name"]，而 protocols.py 的 openai 分支**没有**做对应的归一化。
# 于是 name 恒为空串，模型返回的每次工具调用都被判成「未注册的工具」。
#
# 上面的 test_openai_frame_unchanged 只覆盖了 content / reasoning，
# 恰好漏掉 tool_calls —— 所以那次改动带着 178 个测试全绿上了线，
# 直到真正调用工具时才炸。
# ----------------------------------------------------------------------

def test_openai_tool_call_frame_is_flattened():
    """OpenAI 原始分片是嵌套的，解析后必须是平铺结构。

    上游形状：
        {"index":0,"id":"c1","function":{"name":"...","arguments":"..."}}
    llm.py 读的形状：
        {"index":0,"id":"c1","name":"...","arguments":"..."}

    这两者之间必须有人做转换，否则 name 永远是空串。
    """
    kind, value = protocols.parse_frame(
        {"choices": [{"delta": {"tool_calls": [
            {"index": 0, "id": "call_abc", "type": "function",
             "function": {"name": "weather__get_weather",
                          "arguments": '{"city":"北京"}'}},
        ]}}]},
        "openai",
    )

    assert kind == "tool_call"
    # 核心断言：name 不能是空串。
    #    故障期间这里恒为 ""，正是「未注册的工具: 」的来源。
    assert value[0]["name"] == "weather__get_weather"
    assert value[0]["arguments"] == '{"city":"北京"}'
    assert value[0]["id"] == "call_abc"
    assert value[0]["index"] == 0


def test_openai_tool_call_partial_fragments_keep_index():
    """流式下 name/arguments 分多帧到达，每帧都要带 index 才能归并。"""
    kind1, v1 = protocols.parse_frame(
        {"choices": [{"delta": {"tool_calls": [
            {"index": 1, "id": "c9",
             "function": {"name": "search__", "arguments": ""}}]}}]},
        "openai")
    kind2, v2 = protocols.parse_frame(
        {"choices": [{"delta": {"tool_calls": [
            {"index": 1, "function": {"name": "web_search",
                                      "arguments": '{"q":'}}]}}]},
        "openai")

    assert kind1 == kind2 == "tool_call"
    # 同一个 index 才能拼回一次调用；丢了 index 会把两次调用混在一起
    assert v1[0]["index"] == v2[0]["index"] == 1
    assert v1[0]["name"] == "search__"
    assert v2[0]["name"] == "web_search"


def test_openai_tool_call_tolerates_already_flat_shape():
    """上游若已给平铺结构，也不能解析成空名。

    双保险：嵌套与平铺两种形态都要能取到 name。
    """
    kind, value = protocols.parse_frame(
        {"choices": [{"delta": {"tool_calls": [
            {"index": 0, "id": "c1", "name": "math_calculator__calculator",
             "arguments": "{}"},
        ]}}]},
        "openai",
    )

    assert kind == "tool_call"
    assert value[0]["name"] == "math_calculator__calculator"


def test_normalized_tool_calls_survive_llm_client_conversion():
    """端到端形状校验：protocols 产出的字段，llm.py 必须能直接读。

    这条测的是两个模块之间的**契约**，而不是任一模块自身。
    故障的成因正是「protocols 产出的形状」与「llm.py 期望的形状」不一致，
    而两边各自的测试都是绿的。
    """
    from app.client.llm import LlmClient

    _, value = protocols.parse_frame(
        {"choices": [{"delta": {"tool_calls": [
            {"index": 0, "id": "c1",
             "function": {"name": "system__get_current_time", "arguments": "{}"}},
        ]}}]},
        "openai",
    )

    deltas = LlmClient._to_tool_call_deltas(value)

    assert len(deltas) == 1
    assert deltas[0].name == "system__get_current_time"
    assert deltas[0].arguments == "{}"
    assert deltas[0].parsed_arguments() == {}



# ----------------------------------------------------------------------
# usage
# ----------------------------------------------------------------------

def test_anthropic_usage_normalized_to_openai_shape():
    usage = protocols.normalize_usage(
        {"input_tokens": 10, "output_tokens": 5}, "anthropic")
    assert usage == {"prompt_tokens": 10, "completion_tokens": 5, "total_tokens": 15}


def test_openai_usage_passthrough():
    raw = {"prompt_tokens": 1, "completion_tokens": 2, "total_tokens": 3}
    assert protocols.normalize_usage(raw, "openai") == raw
