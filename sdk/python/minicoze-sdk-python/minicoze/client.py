# -*- coding: utf-8 -*-
"""MiniCoze Python SDK。

对外调用封装：同步 run + 流式 stream，内置指数退避重试与 SSE 解析。
与 Java SDK 同口径：429 / 5xx 可重试，401 / 400 与业务码错误不重试。

用法：:
    client = MinicozeClient("http://localhost:8080/api", "sk-xxx")
    resp = client.run([{"role": "user", "content": "你好"}])
    print(resp["data"]["content"])
"""
from __future__ import annotations

import json
import time
from typing import Any, Callable, Dict, List, Optional

import requests


class MinicozeError(Exception):
    """调用失败。携带业务码 / HTTP 状态 / traceId 便于排查。"""

    def __init__(self, message: str, code: Optional[int] = None,
                 http_status: Optional[int] = None, trace_id: Optional[str] = None):
        super().__init__(message)
        self.code = code
        self.http_status = http_status
        self.trace_id = trace_id

    def __str__(self) -> str:  # pragma: no cover - 仅展示
        parts = [super().__str__()]
        if self.code is not None:
            parts.append("code=%s" % self.code)
        if self.http_status is not None:
            parts.append("http=%s" % self.http_status)
        if self.trace_id:
            parts.append("traceId=%s" % self.trace_id)
        return " ".join(parts)


class StreamHandler:
    """流式回调。所有方法默认空实现，只重写关心的那几个。"""

    def on_start(self, data: Dict[str, Any]) -> None: ...
    def on_token(self, data: Dict[str, Any]) -> None: ...
    def on_tool_call(self, data: Dict[str, Any]) -> None: ...
    def on_tool_result(self, data: Dict[str, Any]) -> None: ...
    def on_reference(self, data: Dict[str, Any]) -> None: ...
    def on_done(self, data: Dict[str, Any]) -> None: ...
    def on_error(self, data: Dict[str, Any]) -> None: ...


class MinicozeClient:
    def __init__(self, base_url: str, api_key: str,
                 timeout: float = 120.0, max_retries: int = 3):
        self.base_url = base_url.rstrip("/")
        self.api_key = api_key
        self.timeout = timeout
        self.max_retries = max_retries

    # ---------- 同步 ----------

    def run(self, messages: List[Dict[str, str]],
            agent_id: Optional[str] = None,
            timeout: Optional[float] = None) -> Dict[str, Any]:
        """同步调用，等服务端把整条流聚合成 JSON 后一次返回。

        :param messages: 消息列表，[{"role":"user","content":"..."}]
        :param agent_id: 智能体 ID。省略时走 Key 绑定关系（地址不带 agentId）
        """
        url = self._agent_url(agent_id, "run")
        return self._request("POST", url, {"messages": messages},
                             accept="application/json", timeout=timeout)

    # ---------- 流式 ----------

    def stream(self, messages: List[Dict[str, str]],
               handler: Optional[StreamHandler] = None,
               agent_id: Optional[str] = None) -> None:
        """流式调用，逐帧回调。handler 为空时用一个丢弃所有事件的空处理器。

        以 ``start`` 开始、``done`` 或 ``error`` 结束。
        """
        handler = handler or StreamHandler()
        url = self._agent_url(agent_id, "stream")

        attempt = 0
        while True:
            attempt += 1
            try:
                resp = self._raw_post(url, {"messages": messages},
                                      accept="text/event-stream")
                if resp.status_code != 200:
                    self._raise_http(resp)
                self._consume_sse(resp, handler)
                return
            except MinicozeError:
                raise
            except requests.RequestException as e:
                if attempt > self.max_retries:
                    raise MinicozeError("网络异常：%s" % e, http_status=0) from e
                self._sleep(attempt)

    # ---------- 内部 ----------

    def _agent_url(self, agent_id: Optional[str], action: str) -> str:
        if agent_id:
            return "%s/v1/agents/%s/%s" % (self.base_url, agent_id, action)
        return "%s/v1/agents/%s" % (self.base_url, action)

    def _request(self, method: str, url: str, body: Dict[str, Any],
                 accept: str, timeout: Optional[float]) -> Dict[str, Any]:
        attempt = 0
        while True:
            attempt += 1
            try:
                resp = self._raw_post(url, body, accept=accept, timeout=timeout)
                if resp.status_code != 200:
                    self._raise_http(resp)
                payload = resp.json()
                code = payload.get("code")
                if code != 0:
                    raise MinicozeError(
                        payload.get("message", "业务失败"),
                        code=code, trace_id=payload.get("traceId"))
                return payload
            except MinicozeError:
                raise
            except requests.RequestException as e:
                if attempt > self.max_retries:
                    raise MinicozeError("网络异常：%s" % e, http_status=0) from e
                self._sleep(attempt)

    def _raw_post(self, url: str, body: Dict[str, Any],
                  accept: str, timeout: Optional[float] = None) -> requests.Response:
        headers = {
            "Authorization": "Bearer " + self.api_key,
            "Content-Type": "application/json",
            "Accept": accept,
        }
        return requests.post(url, json=body, headers=headers,
                             timeout=timeout or self.timeout, stream=accept == "text/event-stream")

    def _raise_http(self, resp: requests.Response) -> None:
        text = resp.text
        code = None
        trace_id = None
        try:
            payload = resp.json()
            code = payload.get("code")
            trace_id = payload.get("traceId")
        except ValueError:
            pass
        # 429 / 5xx 可重试，其余直接抛
        raise MinicozeError(text or "HTTP %s" % resp.status_code,
                            code=code, http_status=resp.status_code, trace_id=trace_id)

    @staticmethod
    def _sleep(attempt: int) -> None:
        # 指数退避：0.5s、1s、2s... 封顶 8s
        time.sleep(min(0.5 * (2 ** (attempt - 1)), 8.0))

    def _consume_sse(self, resp: requests.Response, handler: StreamHandler) -> None:
        event = "message"
        data_lines: List[str] = []
        for raw in resp.iter_lines(decode_unicode=True):
            if raw is None:
                continue
            line = raw
            if line == "":
                # 空行 = 一个事件结束（SSE 规范以空行分隔事件）
                self._dispatch(event, data_lines, handler)
                event = "message"
                data_lines = []
                continue
            if line.startswith(":"):
                continue
            if line.startswith("event:"):
                event = line[6:].strip()
            elif line.startswith("data:"):
                data_lines.append(line[5:].strip())
        if data_lines:
            self._dispatch(event, data_lines, handler)

    @staticmethod
    def _dispatch(event: str, data_lines: List[str], handler: StreamHandler) -> None:
        if not data_lines:
            return
        try:
            data = json.loads("\n".join(data_lines))
        except ValueError:
            data = {}
        method = getattr(handler, "on_" + event, None)
        if method is not None:
            method(data)
