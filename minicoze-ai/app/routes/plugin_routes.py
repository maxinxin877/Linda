from fastapi import APIRouter, HTTPException
from pydantic import BaseModel
from typing import Any, Dict, Optional

from app.agent.plugin_tools import AVAILABLE_TOOLS
from app.agent.custom_http import invoke_custom_http

# 创建一个路由实例，以后在 main.py 里统一注册
# 这里的 prefix 保持 /tools，因为外层 router.py 已经统一加了 /ai
router = APIRouter(prefix="/tools", tags=["Plugin Tools"])

class InvokeRequest(BaseModel):
    args: Dict[str, Any]
    # 自定义 HTTP 工具的请求配置，由 Java 侧解密后随请求下发。
    # 内置工具不带这个字段（None），走注册表里的实现。
    definition: Optional[Dict[str, Any]] = None

@router.post("/{tool_name}/invoke")
def invoke_tool(tool_name: str, request: InvokeRequest):
    # 注册表优先，且必须是第一判断：即使 Java 侧的命名冲突校验被绕过，
    # 这里也不会让自建工具顶替内置实现（内置工具的行为是平台承诺，不能由数据决定）
    tool = AVAILABLE_TOOLS.get(tool_name)
    if tool:
        try:
            result = tool.invoke(request.args)
            return {"success": True, "data": result, "error": None}
        except Exception as e:
            return {"success": False, "data": None, "error": str(e)}

    # 注册表没命中时，只有下发了 definition 才走自定义执行器。
    # 否则仍然 404：把所有未注册的工具名都当成"自定义工具"去执行，
    # 用户看到的会是"请求失败: 工具未配置请求地址"，而不是"工具不存在"，
    # 排查方向会被完全带偏。
    if not request.definition:
        raise HTTPException(status_code=404, detail="Tool not found")

    try:
        result = invoke_custom_http(request.definition, request.args)
        return {"success": True, "data": result, "error": None}
    except Exception as e:
        return {"success": False, "data": None, "error": str(e)}
