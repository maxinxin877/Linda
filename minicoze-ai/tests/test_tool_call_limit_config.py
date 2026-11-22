from app.agent.schema import AgentRunRequest, AgentRuntimeContext, TOOL_CALL_LIMIT_DEFAULT


def _request(value):
    return AgentRunRequest(
        context=AgentRuntimeContext(),
        toolCallLimit=value,
    )


def test_tool_call_limit_uses_agent_request_value():
    assert _request(5).tool_call_limit_or_default() == 5


def test_tool_call_limit_defaults_for_missing_or_invalid_values():
    assert _request(None).tool_call_limit_or_default() == TOOL_CALL_LIMIT_DEFAULT
    assert _request(0).tool_call_limit_or_default() == TOOL_CALL_LIMIT_DEFAULT
    assert _request(-1).tool_call_limit_or_default() == TOOL_CALL_LIMIT_DEFAULT
