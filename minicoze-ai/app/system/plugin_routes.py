from fastapi import APIRouter, HTTPException
from pydantic import BaseModel
from typing import Dict, Any
from app.client.plugin_tools import AVAILABLE_TOOLS

# 创建一个路由实例，以后在 main.py 里统一注册
# 这里的 prefix 保持 /tools，因为外层 router.py 已经统一加了 /ai
router = APIRouter(prefix="/tools", tags=["Plugin Tools"])

class InvokeRequest(BaseModel):
    args: Dict[str, Any]

@router.post("/{tool_name}/invoke")
def invoke_tool(tool_name: str, request: InvokeRequest):
    tool = AVAILABLE_TOOLS.get(tool_name)
    if not tool:
        raise HTTPException(status_code=404, detail="Tool not found")
    
    try:
        result = tool.invoke(request.args)
        return {"success": True, "data": result, "error": None}
    except Exception as e:
        return {"success": False, "data": None, "error": str(e)}