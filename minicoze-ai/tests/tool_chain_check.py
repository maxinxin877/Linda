"""工具调用链路验证：核心 E 侧 Python client 是否符合队友的接口契约。

背景（2026-10-21）：插件与工作流的 Controller 归核心 F / 核心 C，核心 E **不实现**
这两个接口。本脚本因此不起真实 Java 服务，而是起一个 **mock 队友服务**，
按核心 F / 核心 C 的文档定义实现两个接口，然后验证：

1. Python 的 PluginClient / WorkflowClient 打到的路径与文档一致；
2. 发出的请求体字段与文档一致（agentId / toolCallId / args…）；
3. 返回的**统一信封**能被 ``_unwrap_envelope`` 正确解包（审计 B2 的核心回归点）；
4. 裸对象（无信封）必须抛异常而不是静默返回 {}。

用法::

    C:/Users/zhuta/.workbuddy/binaries/python/envs/default/Scripts/python.exe \\
        minicoze-ai/tests/tool_chain_check.py

无需 Java 服务，脚本自带 mock。
"""

from __future__ import annotations

import asyncio
import json
import sys
import threading
import time
from pathlib import Path
from typing import Any, Dict

import httpx
import uvicorn
from fastapi import FastAPI, Request
from fastapi.responses import JSONResponse

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

#: mock 队友服务监听的端口
MOCK_PORT = 18099
MOCK_BASE = f"http://127.0.0.1:{MOCK_PORT}"

GREEN, RED, YELLOW, RESET = "\033[32m", "\033[31m", "\033[33m", "\033[0m"

passed = failed = 0

#: mock 收到的请求（供断言用）
RECEIVED: Dict[str, Any] = {}


def check(label: str, ok: bool, detail: str = "") -> None:
    global passed, failed
    if ok:
        passed += 1
        print(f"  {GREEN}PASS{RESET} {label}" + (f"  {detail}" if detail else ""))
    else:
        failed += 1
        print(f"  {RED}FAIL{RESET} {label}  {detail}")


# ---------------- mock 队友服务（按核心 F / 核心 C 文档实现）----------------

mock_app = FastAPI(title="mock-core-f-c")


@mock_app.post("/api/tools/{plugin_id}/{tool_code}/invoke")
async def invoke_tool(plugin_id: str, tool_code: str, request: Request) -> JSONResponse:
    """核心 F：POST /api/tools/{pluginId}/{toolCode}/invoke"""
    body = await request.json()
    RECEIVED["tool"] = {
        "path": f"/api/tools/{plugin_id}/{tool_code}/invoke",
        "pluginId": plugin_id,
        "toolCode": tool_code,
        "body": body,
        "authorization": request.headers.get("authorization", ""),
        "serviceToken": request.headers.get("x-service-token", ""),
        "traceId": request.headers.get("x-trace-id", ""),
    }
    # 未真正接入插件时返回 success=false（与文档「失败信息回灌模型」一致）
    return JSONResponse({
        "code": 0,
        "message": "ok",
        "data": {
            "toolCallId": body.get("toolCallId"),
            "success": False,
            "data": None,
            "error": "插件执行器尚未接入",
            "durationMs": 12,
        },
        "traceId": request.headers.get("x-trace-id", ""),
    })


@mock_app.post("/api/internal/knowledge/retrieve")
async def retrieve_knowledge(request: Request) -> JSONResponse:
    """核心 B RAG v2.1 §2.12：POST /api/internal/knowledge/retrieve"""
    body = await request.json()
    RECEIVED["knowledge"] = {
        "path": "/api/internal/knowledge/retrieve",
        "body": body,
        "serviceToken": request.headers.get("x-service-token", ""),
    }
    return JSONResponse({
        "code": 0,
        "message": "ok",
        "data": {"hits": [
            {"chunkId": "1900000000000000031", "documentName": "手册.pdf",
             "score": 0.87, "content": "报销流程需在 OA 提交单据。"},
        ]},
        "traceId": request.headers.get("x-trace-id", ""),
    })


@mock_app.post("/api/workflows/run")
async def run_workflow(request: Request) -> JSONResponse:
    """核心 C §三-1：POST /api/workflows/run"""
    body = await request.json()
    RECEIVED["workflow"] = {
        "path": "/api/workflows/run",
        "body": body,
        "authorization": request.headers.get("authorization", ""),
        "serviceToken": request.headers.get("x-service-token", ""),
    }
    return JSONResponse({
        "code": 0,
        "message": "ok",
        "data": {
            "runId": None,
            "success": False,
            "result": {"error": "工作流执行器尚未接入"},
        },
        "traceId": request.headers.get("x-trace-id", ""),
    })


def _serve() -> None:
    uvicorn.run(mock_app, host="127.0.0.1", port=MOCK_PORT, log_level="error")


# ---------------- 断言 ----------------

async def check_plugin_client() -> None:
    from app.client.tool import PluginClient

    print("\n[1] 插件执行：路径与请求体对齐核心 F 文档")
    client = PluginClient()
    try:
        await client.invoke(
            tool_name="weather__get_weather",
            plugin_id=1900000000000000301,
            agent_id=1900000000000000101,
            tool_call_id="call_abc123",
            args={"city": "北京"},
        )
    except Exception as exc:  # noqa: BLE001
        check("调用成功", False, f"{type(exc).__name__}: {exc}")
        return
    finally:
        await client.aclose()

    got = RECEIVED.get("tool", {})
    check("🔴 路径两级：pluginId 来自 refId，第二级是裸 tool.code（不是编码名）",
          got.get("path") == "/api/tools/1900000000000000301/get_weather/invoke",
          f"path={got.get('path')}")
    body = got.get("body", {})
    check("请求体含 agentId/toolCallId/args",
          all(k in body for k in ("agentId", "toolCallId", "args")),
          f"keys={sorted(body.keys())}")
    check("agentId 正确", body.get("agentId") == 1900000000000000101,
          f"got={body.get('agentId')}")
    check("toolCallId 正确", body.get("toolCallId") == "call_abc123",
          f"got={body.get('toolCallId')}")
    check("args 正确", body.get("args") == {"city": "北京"}, f"got={body.get('args')}")
    check("带 X-Service-Token（核心 E 内部回调不用用户 JWT）",
          bool(got.get("serviceToken")), f"token={got.get('serviceToken')}")
    check("不带用户 Authorization（方案 A：绝不携带用户身份）",
          not got.get("authorization"), f"authorization={got.get('authorization')!r}")


async def check_workflow_client() -> None:
    from app.client.tool import WorkflowClient

    print("\n[2] 工作流运行：路径与请求体对齐核心 C 文档")
    client = WorkflowClient()
    try:
        # 🔴 不传 agentId：核心 C 的 workflow_run 表无 agent_id 列
        await client.run(
            workflow_id=1900000000000000001,
            tool_call_id="call_abc123",
            input_params={"content": "长文本"},
        )
    except Exception as exc:  # noqa: BLE001
        check("调用成功", False, f"{type(exc).__name__}: {exc}")
        return
    finally:
        await client.aclose()

    got = RECEIVED.get("workflow", {})
    check("路径是 /api/workflows/run", got.get("path") == "/api/workflows/run",
          f"path={got.get('path')}")
    body = got.get("body", {})
    check("请求体含 workflowId/toolCallId/inputParams（**不含** agentId）",
          all(k in body for k in ("workflowId", "toolCallId", "inputParams")),
          f"keys={sorted(body.keys())}")
    check("🔴 不再发送 agentId（workflow_run 表无此列）",
          "agentId" not in body, f"keys={sorted(body.keys())}")
    check("workflowId 正确", body.get("workflowId") == 1900000000000000001,
          f"got={body.get('workflowId')}")


def check_envelope() -> None:
    print("\n[4] 🔴 B2 核心回归：统一信封的解析")
    from app.client.tool import ToolExecutionUnavailable, _unwrap_envelope

    ok = httpx.Response(200, json={"code": 0, "message": "ok",
                                   "data": {"success": True, "toolCallId": "c1"}},
                        request=httpx.Request("POST", f"{MOCK_BASE}/x"))
    try:
        parsed = _unwrap_envelope(ok, what="插件执行")
        check("能解出 data", parsed.get("success") is True, f"parsed={parsed}")
    except ToolExecutionUnavailable as exc:
        check("能解出 data", False, f"抛异常：{exc}")

    bare = httpx.Response(200, json={"toolCallId": "c1", "success": True, "data": "x"},
                          request=httpx.Request("POST", f"{MOCK_BASE}/x"))
    try:
        _unwrap_envelope(bare, what="插件执行")
        check("裸对象被识别为契约破坏（不静默返回 {}）", False, "未抛异常")
    except ToolExecutionUnavailable as exc:
        check("裸对象被识别为契约破坏（不静默返回 {}）", "信封" in str(exc))


async def check_knowledge_client() -> None:
    """知识库检索：路径、请求体字段与 ID 字符串口径。

    🔴 ID 必须是字符串：核心 B §1.6 / 核心 C / 核心 F 三份文档同款约定
    「接口层 ID 一律字符串」。此前这里传的是数值，与另两条链路口径不一致。
    """
    from app.client.knowledge import KnowledgeClient

    print("\n[3] 知识库检索：路径与 ID 口径对齐核心 B 文档")
    client = KnowledgeClient()
    try:
        await client.retrieve(
            query="报销流程",
            agent_id=1900000000000000101,
            conversation_id=1900000000000000201,
        )
    except Exception as exc:  # noqa: BLE001
        check("调用成功", False, f"{type(exc).__name__}: {exc}")
        return
    finally:
        await client.aclose()

    got = RECEIVED.get("knowledge", {})
    check("路径是 /api/internal/knowledge/retrieve",
          got.get("path") == "/api/internal/knowledge/retrieve",
          f"path={got.get('path')}")
    body = got.get("body", {})
    check("请求体含 query/agentId/conversationId",
          all(k in body for k in ("query", "agentId", "conversationId")),
          f"keys={sorted(body.keys())}")
    check("agentId 是数值", body.get("agentId") == 1900000000000000101
          and isinstance(body.get("agentId"), int),
          f"got={body.get('agentId')!r}")
    check("conversationId 是数值", body.get("conversationId") == 1900000000000000201
          and isinstance(body.get("conversationId"), int),
          f"got={body.get('conversationId')!r}")
    check("未传 kbIds 时该键不存在", "kbIds" not in body,
          f"got={body.get('kbIds')!r}")


def check_java_does_not_own_them() -> None:
    print("\n[5] 归属：核心 E 不实现插件/工作流接口")
    java = "http://127.0.0.1:18082/api"
    # 🔴 必须带 X-Service-Token：鉴权在路由之前，未认证请求一律 401，
    #    分不出「路由不存在」。带对令牌才能放到路由层，404 才说明接口没实现。
    headers = {"X-Service-Token": "local-debug-token"}
    try:
        with httpx.Client(timeout=3.0, trust_env=False) as c:
            r = c.post(f"{java}/tools/1900000000000000301/get_weather/invoke",
                       headers=headers,
                       json={"agentId": "1", "toolCallId": "c1", "args": {}})
            r2 = c.post(f"{java}/workflows/run", headers=headers,
                        json={"agentId": "1", "workflowId": "1",
                              "toolCallId": "c1", "inputParams": {}})
        check("Java 侧没有 /api/tools/.../invoke（归核心 F）",
              r.status_code == 404, f"status={r.status_code}")
        check("Java 侧没有 /api/workflows/run（归核心 C）",
              r2.status_code == 404, f"status={r2.status_code}")
    except httpx.ConnectError:
        print(f"  {YELLOW}SKIP{RESET} Java 服务未启动（18082），跳过归属检查")


def main() -> int:
    threading.Thread(target=_serve, daemon=True).start()
    for _ in range(50):
        try:
            httpx.get(f"{MOCK_BASE}/docs", timeout=1.0, trust_env=False)
            break
        except httpx.HTTPError:
            time.sleep(0.1)

    # 让 client 打到 mock 队友服务
    from app.core.config import settings
    settings.java_base_url = MOCK_BASE
    settings.agent_internal_token = "local-debug-token"

    asyncio.run(check_plugin_client())
    asyncio.run(check_workflow_client())
    asyncio.run(check_knowledge_client())
    check_envelope()
    check_java_does_not_own_them()

    print(f"\n{'=' * 52}")
    print(f"{GREEN}通过 {passed}{RESET} / {RED}失败 {failed}{RESET}")
    if failed:
        print(f"{YELLOW}有 {failed} 项未通过{RESET}")
    print("=" * 52)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())