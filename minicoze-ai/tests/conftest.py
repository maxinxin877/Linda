"""全局测试夹具。

目前只做一件事：用例之间清掉共享 HTTP 连接池单例。
"""

from __future__ import annotations

import pytest


@pytest.fixture(autouse=True)
def _reset_shared_http_pool():
    """每个用例开始前清空 ``http_pool`` 的懒加载单例。

    为什么必须清：``tests/test_agent_runtime.py`` 里有用例用
    ``monkeypatch.setattr(llm_module.httpx, "AsyncClient", _FakeClient)``
    替换全局 ``httpx.AsyncClient``。此时若有代码调用 ``shared_client()``，
    那个假客户端会被**缓存进单例**；monkeypatch 撤销只还原类属性，
    不会还原单例。

    后果不是「测试变慢」，而是后续任何 ``shared_client()`` 调用都会碰到
    一个没有 ``is_closed`` 属性的假对象，直接抛 ``AttributeError`` ——
    再被 runtime 兜成 50000「服务内部错误」。表现为**单跑绿、全量红**，
    而且报错方向完全指错地方（看起来像业务代码坏了）。

    只置 None、不 aclose：关闭需要 await，而这里要覆盖同步与异步两类用例；
    遗留的客户端对象由 GC 回收，httpx 的未关闭告警在改造前就存在。
    """
    from app.core import http_pool

    http_pool._client = None
    yield
    http_pool._client = None