"""自定义 HTTP 工具执行器的行为锁。

锁住四条"看起来能跑、其实会错"的规则：
1. URL 占位符的值必须 URL 编码 —— 否则模型传 ``A/123`` 会改变路径结构；
2. 被占位符消费掉的参数不得再出现在 query / body 里 —— 否则同一个值发两遍；
3. 两个映射都不声明时按方法推断去向（GET → query，POST → body）；
4. 非 JSON 响应不能抛异常 —— 已经拿到状态码就说明这次调用是通的。

这里用真实的本地 HTTP 服务而不是 Mock：执行器的职责就是"把参数摆到对的位置"，
Mock 掉 requests 之后就只剩"我调用了它一次"，摆错位置照样绿。
"""

from __future__ import annotations

import json
import os
import sys
import threading
from http.server import BaseHTTPRequestHandler, HTTPServer
from typing import Any, Dict
from urllib.parse import parse_qs, urlparse

import pytest

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

from app.agent.custom_http import invoke_custom_http


class _Recorder(BaseHTTPRequestHandler):
    """把收到的请求原样记进 received，再回一份 JSON。"""

    received: Dict[str, Any] = {}
    reply_body = b'{"ok": true}'
    reply_content_type = "application/json"

    def do_GET(self):  # noqa: N802 （BaseHTTPRequestHandler 的命名约定）
        self._record("GET")

    def do_POST(self):  # noqa: N802
        self._record("POST")

    def _record(self, method: str) -> None:
        parsed = urlparse(self.path)
        length = int(self.headers.get("Content-Length", 0) or 0)
        raw = self.rfile.read(length) if length else b""
        type(self).received = {
            "method": method,
            "path": parsed.path,
            "query": parse_qs(parsed.query),
            "headers": {key.lower(): value for key, value in self.headers.items()},
            "body": json.loads(raw) if raw else None,
        }
        self.send_response(200)
        self.send_header("Content-Type", type(self).reply_content_type)
        self.send_header("Content-Length", str(len(type(self).reply_body)))
        self.end_headers()
        self.wfile.write(type(self).reply_body)

    def log_message(self, *args):  # 静音，否则每条请求都会打一行到 stderr
        return


@pytest.fixture()
def server():
    _Recorder.received = {}
    _Recorder.reply_body = b'{"ok": true}'
    _Recorder.reply_content_type = "application/json"
    httpd = HTTPServer(("127.0.0.1", 0), _Recorder)
    thread = threading.Thread(target=httpd.serve_forever, daemon=True)
    thread.start()
    try:
        yield f"http://127.0.0.1:{httpd.server_address[1]}"
    finally:
        httpd.shutdown()
        httpd.server_close()


def test_path_placeholder_is_url_encoded(server):
    """占位符里的斜杠必须被编码，否则会从"一个参数值"变成"两级路径"。"""
    result = invoke_custom_http(
        {"url": server + "/orders/{orderId}", "method": "GET"},
        {"orderId": "A/123"},
    )

    assert result["status_code"] == 200
    assert _Recorder.received["path"] == "/orders/A%2F123"


def test_placeholder_value_not_repeated_in_query(server):
    """占位符消费掉的参数不能再进 query，否则同一个值发两遍。"""
    invoke_custom_http(
        {"url": server + "/orders/{orderId}", "method": "GET"},
        {"orderId": "A1", "verbose": "1"},
    )

    assert _Recorder.received["query"] == {"verbose": ["1"]}


def test_explicit_query_mapping_drops_undeclared(server):
    """显式声明 queryParams 时，没声明的参数必须丢弃，而不是偷偷塞进 query。"""
    invoke_custom_http(
        {
            "url": server + "/search",
            "method": "GET",
            "queryParams": ["q"],
            "bodyParams": [],
        },
        {"q": "coze", "secret": "leak"},
    )

    assert _Recorder.received["query"] == {"q": ["coze"]}


def test_post_defaults_to_json_body(server):
    """两个映射都不声明时，POST 的参数走请求体，并补上 Content-Type。"""
    invoke_custom_http(
        {"url": server + "/echo", "method": "POST"},
        {"a": 1, "b": "two"},
    )

    assert _Recorder.received["method"] == "POST"
    assert _Recorder.received["body"] == {"a": 1, "b": "two"}
    assert _Recorder.received["headers"]["content-type"].startswith("application/json")


def test_get_defaults_to_query(server):
    """GET 不声明映射时，参数走 query 而不是请求体。"""
    invoke_custom_http(
        {"url": server + "/weather", "method": "GET"},
        {"city": "杭州"},
    )

    assert _Recorder.received["query"] == {"city": ["杭州"]}
    assert _Recorder.received["body"] is None


def test_custom_headers_are_sent(server):
    """请求头原样发出（加密/解密在外面那一层，执行器只管发）。"""
    invoke_custom_http(
        {"url": server + "/secure", "method": "GET", "headers": {"X-Api-Key": "k-123"}},
        {},
    )

    assert _Recorder.received["headers"]["x-api-key"] == "k-123"


def test_missing_placeholder_argument_raises(server):
    """占位符没有对应入参时必须报错，不能把 {id} 原样发给对方。"""
    with pytest.raises(ValueError) as exc:
        invoke_custom_http({"url": server + "/x/{missing}", "method": "GET"}, {})

    assert "missing" in str(exc.value)


def test_non_json_response_is_returned_as_text(server):
    """非 JSON 响应不抛异常：拿到了状态码就说明这次调用是通的。"""
    _Recorder.reply_body = b"<html>oops</html>"
    _Recorder.reply_content_type = "text/html"

    result = invoke_custom_http({"url": server + "/page", "method": "GET"}, {})

    assert result["status_code"] == 200
    assert result["body"] == "<html>oops</html>"


def test_empty_url_raises():
    """url 缺失是配置问题，报错要能直接指出原因。"""
    with pytest.raises(ValueError) as exc:
        invoke_custom_http({"method": "GET"}, {})

    assert "请求地址" in str(exc.value)
