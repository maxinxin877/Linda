"""上游模型失败时的错误码与文案。

钉的是「用户能不能自己看懂并解决」这件事：
2026-11-20 账号欠费那次，上游返回 HTTP 402，被统一兜成 50000
「服务内部错误」，用户只能翻日志才知道是余额不足，白等三天。

所以这里断言两个层面：
  1. 业务码：401/403/429/402 必须各有专属码，不能再是 50000
  2. 文案与 detail：气泡上要是人话，上游原文必须留在 detail 里供排障
"""

from __future__ import annotations

import httpx
import pytest

from app.client import llm as llm_module
from app.client.llm import LlmClient
from app.errors import ErrorCode, LLMError

#: import 期的真实实现。
#:
#: 为什么要在模块导入时就抓住：``shared_client`` 会被别的测试文件
#: monkeypatch 掉 ``httpx.AsyncClient``，而 http_pool 的懒加载单例一旦在
#: 那个窗口里被创建，就会缓存成一个假客户端（monkeypatch 撤销也不会换回来）。
#: 于是本文件的用例在全量运行时拿到的是别人的假客户端 ——
#: 单跑绿、全量红。这里保存原始函数，每个用例结束都还原到它。
_REAL_SHARED_CLIENT = llm_module.shared_client


def _client_with_response(status_code: int, body: bytes) -> LlmClient:
    """把共享连接池换成固定响应的桩。

    必须换 ``shared_client`` 而不是注入 transport：生产代码走的就是
    ``shared_client()`` 这条路径，绕过它测出来的行为不算数。
    """

    def handler(request: httpx.Request) -> httpx.Response:
        return httpx.Response(status_code, content=body)

    stub = httpx.AsyncClient(transport=httpx.MockTransport(handler))
    llm_module.shared_client = lambda: stub  # type: ignore[assignment]
    return LlmClient(
        base_url="https://api.deepseek.com/v1",
        api_key="sk-test",
        protocol="openai",
    )


async def _consume(client: LlmClient) -> None:
    """驱动生成器直到它抛出异常。

    不能写成 ``await client.stream_chat(...)``：它返回的是异步生成器，
    异常要等到迭代时才抛。
    """
    async for _ in client.stream_chat(messages=[{"role": "user", "content": "hi"}],
                                     model="deepseek-flash"):
        pass


@pytest.fixture(autouse=True)
def _restore_shared_client():
    yield
    # 还原到 import 期抓住的真实实现，而不是「本用例开始时的那个」
    # —— 后者可能已经被别的文件换成假货了
    llm_module.shared_client = _REAL_SHARED_CLIENT


@pytest.mark.asyncio
@pytest.mark.parametrize(
    ("status", "expected_code"),
    [
        (401, ErrorCode.MODEL_AUTH_FAILED),
        (403, ErrorCode.MODEL_AUTH_FAILED),
        (402, ErrorCode.MODEL_QUOTA_EXCEEDED),
        (429, ErrorCode.MODEL_RATE_LIMITED),
        (500, ErrorCode.UPSTREAM_ERROR),
        (404, ErrorCode.UPSTREAM_ERROR),
    ],
)
async def test_upstream_status_maps_to_dedicated_code(status: int, expected_code: int):
    """上游状态码必须映射成专属业务码；5xx/404 归「下游不可用」。"""
    client = _client_with_response(status, b'{"error":"boom"}')

    with pytest.raises(LLMError) as excinfo:
        await _consume(client)

    assert excinfo.value.code == expected_code, (
        f"HTTP {status} 应映射为 {expected_code}，实际 {excinfo.value.code}。"
        f"全部兜成 50000 会让用户以为是自己操作错了。"
    )


async def test_quota_error_message_is_human_readable():
    """402 的文案必须点明「额度不足」，不能出现厂商原始 JSON。"""
    client = _client_with_response(
        402,
        b'{"error":{"message":"Insufficient Balance","type":"insufficient_balance_error"}}',
    )

    with pytest.raises(LLMError) as excinfo:
        await _consume(client)

    message = excinfo.value.message
    assert "额度不足" in message, f"文案没点明额度问题：{message}"
    # 原始响应体绝不能再进气泡：那是厂商内部结构，用户看不懂也用不上
    assert "insufficient_balance_error" not in message
    assert "Insufficient Balance" not in message


async def test_upstream_body_is_preserved_in_detail():
    """上游原文必须保留在 detail 里。

    文案变友好与「排障信息不丢」是两件事，不能为了好看把
    request_id 一起扔掉 —— 找厂商对账时它是唯一凭据。
    """
    body = b'{"error":{"message":"Insufficient Balance","request_id":"ec2a2e03-366b"}}'
    client = _client_with_response(402, body)

    with pytest.raises(LLMError) as excinfo:
        await _consume(client)

    detail = excinfo.value.detail
    assert detail["httpStatus"] == 402
    assert "ec2a2e03-366b" in detail["upstreamBody"], (
        f"detail 里没有上游 request_id，排障凭证丢了：{detail}"
    )


async def test_detail_reaches_error_payload():
    """detail 必须真的进 error 帧载荷。

    ``to_payload()`` 是唯一出口，它若丢了 detail，
    上面所有断言都只是在测一个没人读的字段。
    """
    client = _client_with_response(402, b'{"error":{"message":"Insufficient Balance"}}')

    with pytest.raises(LLMError) as excinfo:
        await _consume(client)

    payload = excinfo.value.to_payload()
    assert payload["code"] == ErrorCode.MODEL_QUOTA_EXCEEDED
    assert payload["detail"]["httpStatus"] == 402


async def test_long_upstream_body_is_truncated():
    """上游响应体要截断，防止一条超长响应把日志与 SSE 帧撑爆。"""
    client = _client_with_response(500, b"x" * 5000)

    with pytest.raises(LLMError) as excinfo:
        await _consume(client)

    assert len(excinfo.value.detail["upstreamBody"]) <= 300


# ===== 真实编排链路的集成验证 =====
#
# 上面那些用例只驱动到 LlmClient，覆盖不到「runtime 把异常翻译成 error 帧」
# 这一段。这里起一个真的会回 402 的 HTTP 桩，让 run_agent 完整跑一遍，
# 断言最终交给 Java 的那一帧到底长什么样 —— Java 落库和前端气泡都以它为准。


def _start_stub(status: int, body: bytes):
    """在后台线程起一个固定响应的上游桩，返回 (server, base_url)。"""
    import threading
    from http.server import BaseHTTPRequestHandler, HTTPServer

    class Handler(BaseHTTPRequestHandler):
        def do_POST(self):  # noqa: N802 —— 标准库要求这个名字
            length = int(self.headers.get("Content-Length", 0))
            self.rfile.read(length)
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def log_message(self, *args):  # 静音，别把测试输出淹了
            pass

    server = HTTPServer(("127.0.0.1", 0), Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server, f"http://127.0.0.1:{server.server_address[1]}"


async def test_quota_error_reaches_error_frame_end_to_end():
    """402 必须一路传到 error 帧，且码与文案都是新的。

    这条用例的价值在于「跨模块」：LlmClient 抛对了、但 runtime 若把
    code 吃掉或改写成 50000，用户看到的还是「服务内部错误」。
    """
    from app.agent.schema import AgentRunRequest
    from app.agent.service import run_agent

    server, base_url = _start_stub(
        402,
        b'{"error":{"message":"Insufficient Balance","request_id":"e2e-stub-0001"}}',
    )
    # 自建一个干净客户端，不碰 http_pool 的单例：
    # 那个单例可能被别的测试文件用假 AsyncClient 预热过（见文件头的说明），
    # 借用它会让这条用例的成败取决于「谁先跑」。
    fresh = httpx.AsyncClient(trust_env=False)
    llm_module.shared_client = lambda: fresh
    try:
        request = AgentRunRequest.model_validate({
            "context": {
                "agentConfig": {
                    "agentId": 1,
                    "modelName": "deepseek-flash",
                    "baseUrl": base_url + "/v1",
                    "apiKey": "sk-stub",
                },
                "messages": [{"role": "user", "content": "现在几点了"}],
            },
            "toolCallLimit": 1,
            "timeoutSeconds": 30,
        })

        errors = []
        async for event in run_agent(request):
            if str(event.type).lower().endswith("error") or event.type == "error":
                errors.append(event.data)

        assert errors, "整轮跑完没有产出 error 帧，Java 侧会永远停在 RUNNING"
        payload = errors[0]
        assert payload["code"] == ErrorCode.MODEL_QUOTA_EXCEEDED, (
            f"error 帧里的码是 {payload.get('code')}，不是 50202。"
            f"用户会看到「服务内部错误」而不是「额度不足」。"
        )
        assert "额度不足" in payload["message"]
        assert "Insufficient Balance" not in payload["message"], (
            f"厂商原始 JSON 进气泡了：{payload['message']}"
        )
        assert "e2e-stub-0001" in payload["detail"]["upstreamBody"], (
            "detail 里没保留上游 request_id"
        )
    finally:
        server.shutdown()
        await fresh.aclose()