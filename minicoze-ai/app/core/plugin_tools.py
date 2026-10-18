from abc import ABC, abstractmethod
from typing import Dict, Any
import datetime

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
    name = "get_current_time"
    description = "获取当前的系统时间和日期"
    parameters = {"type": "object", "properties": {}}

    def invoke(self, args: Dict[str, Any]) -> Any:
        return {"current_time": datetime.datetime.now().strftime("%Y-%m-%d %H:%M:%S")}

class EchoTool(BaseTool):
    name = "echo_text"
    description = "回显用户输入的文本"
    parameters = {
        "type": "object",
        "properties": {"text": {"type": "string", "description": "需要回显的文本"}},
        "required": ["text"]
    }
    def invoke(self, args: Dict[str, Any]) -> Any:
        return {"echo": args.get("text", "")}

class WeatherTool(BaseTool):
    name = "get_weather"
    description = "查询指定城市的天气情况"
    parameters = {
        "type": "object",
        "properties": {"city": {"type": "string", "description": "城市名称"}},
        "required": ["city"]
    }
    def invoke(self, args: Dict[str, Any]) -> Any:
        return {"city": args.get("city", "北京"), "weather": "晴天", "temp": "22℃"}

class SearchTool(BaseTool):
    name = "web_search"
    description = "联网搜索最新资讯"
    parameters = {
        "type": "object",
        "properties": {"query": {"type": "string", "description": "搜索关键词"}},
        "required": ["query"]
    }
    def invoke(self, args: Dict[str, Any]) -> Any:
        return {"query": args.get("query", ""), "results": [f"关于 {args.get('query', '')} 的搜索结果"]}

# 统一注册所有工具，方便外部调用
AVAILABLE_TOOLS = {
    "get_current_time": TimeTool(),
    "echo_text": EchoTool(),
    "get_weather": WeatherTool(),
    "web_search": SearchTool()
}