from abc import ABC, abstractmethod
from typing import Dict, Any
import datetime
import requests
import os
from dotenv import load_dotenv

# 引入 FastAPI 的路由和异常处理
from fastapi import APIRouter, HTTPException
from pydantic import BaseModel

load_dotenv()

# 创建路由对象，供 system/router.py 注册使用
router = APIRouter()

# ==================== 基础工具类定义 ====================

class BaseTool(ABC):
    name: str
    description: str
    parameters: dict

    @abstractmethod
    def invoke(self, args: Dict[str, Any]) -> Any:
        pass

    def to_openai_schema(self) -> dict:
        return {
            "type": "function",
            "function": {
                "name": self.name,
                "description": self.description,
                "parameters": self.parameters
            }
        }

class TimeTool(BaseTool):
    name = "system__get_current_time"
    description = "获取当前的系统时间和日期"
    parameters = {"type": "object", "properties": {}}

    def invoke(self, args: Dict[str, Any]) -> Any:
        return {"current_time": datetime.datetime.now().strftime("%Y-%m-%d %H:%M:%S")}

class EchoTool(BaseTool):
    name = "system__echo_text"
    description = "回显用户输入的文本"
    parameters = {
        "type": "object",
        "properties": {"text": {"type": "string", "description": "需要回显的文本"}},
        "required": ["text"]
    }
    
    def invoke(self, args: Dict[str, Any]) -> Any:
        return {"echo": args.get("text", "")}

class WeatherTool(BaseTool):
    name = "weather__get_weather"
    description = "查询指定城市的天气情况"
    parameters = {
        "type": "object",
        "properties": {"city": {"type": "string", "description": "城市名称"}},
        "required": ["city"]
    }
    
    def invoke(self, args: Dict[str, Any]) -> Any:
        city = args.get("city", "北京")
        try:
            url = f"https://wttr.in/{city}?format=j1"
            response = requests.get(url, timeout=5)
            response.raise_for_status()
            data = response.json()
            
            current_condition = data["current_condition"][0]
            
            if "lang_zh" in current_condition:
                weather_desc = current_condition["lang_zh"][0]["value"]
            else:
                weather_desc = current_condition["weatherDesc"][0]["value"]
                
            temp_c = current_condition["temp_C"]
            
            return {
                "city": city,
                "weather": weather_desc,
                "temp": f"{temp_c}℃"
            }
        except Exception as e:
            return {"error": f"查询天气失败: {str(e)}"}

class SearchTool(BaseTool):
    name = "search__web_search"
    description = "当用户询问新闻、最新资讯、实时动态、搜索资料时，【必须】使用此工具进行联网搜索"
    parameters = {
        "type": "object",
        "properties": {"query": {"type": "string", "description": "搜索关键词"}},
        "required": ["query"]
    }
    
    def invoke(self, args: Dict[str, Any]) -> Any:
        query = args.get("query", "")
        api_key = os.getenv("SEARCH_API_KEY")
        
        try:
            url = "https://api.langsearch.com/v1/web-search"
            headers = {
                "Authorization": f"Bearer {api_key}",
                "Content-Type": "application/json"
            }
            payload = {
                "query": query,
                "count": 3
            }
            
            response = requests.post(url, json=payload, headers=headers, timeout=10)
            response.raise_for_status()
            data = response.json()
            
            results = []
            web_pages = data.get("data", {}).get("webPages", {}).get("value", [])
            for item in web_pages:
                title = item.get("name", "无标题")
                snippet = item.get("snippet", "无摘要")
                results.append(f"【{title}】: {snippet}")
                
            if not results:
                return {"query": query, "results": "未找到相关结果"}
                
            return {"query": query, "results": results}
            
        except Exception as e:
            return {"error": f"搜索失败: {str(e)}"}


# ==================== 统一注册所有工具 ====================

AVAILABLE_TOOLS = {
    "system__get_current_time": TimeTool(),
    "system__echo_text": EchoTool(),
    "weather__get_weather": WeatherTool(),
    "search__web_search": SearchTool()
}


# ==================== FastAPI 路由接口 ====================

class InvokeRequest(BaseModel):
    args: Dict[str, Any]

@router.post("/{tool_name}/invoke")
def invoke_tool(tool_name: str, request: InvokeRequest):
    """
    接收 Java 侧传来的工具调用请求，执行对应工具并返回结果。
    """
    # 1. 去字典里找工具
    tool = AVAILABLE_TOOLS.get(tool_name)
    if not tool:
        raise HTTPException(status_code=404, detail="Tool not found")
    
    # 2. 执行工具并返回结果
    try:
        result = tool.invoke(request.args)
        return {
            "toolCallId": "py_call_" + str(int(datetime.datetime.now().timestamp())),
            "success": True,
            "data": result,
            "error": None
        }
    except Exception as e:
        return {
            "toolCallId": "py_call_" + str(int(datetime.datetime.now().timestamp())),
            "success": False,
            "data": None,
            "error": str(e)
        }