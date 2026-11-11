from abc import ABC, abstractmethod
from typing import Dict, Any
import datetime
import requests
import os
from dotenv import load_dotenv

load_dotenv()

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
            # j1 全量三日预报单次要 8 秒以上，改用单行格式（实测 1~4 秒）
            url = f"https://wttr.in/{city}?format=%l|%C|%t"
            response = requests.get(url, timeout=15)
            response.raise_for_status()

            text = response.text.strip()
            if "|" not in text or "Unknown location" in text:
                return {"error": f"未找到城市: {city}（wttr.in 返回: {text}）"}

            _, weather_desc, temp = text.split("|", 2)

            return {
                "city": city,
                "weather": weather_desc.strip(),
                "temp": temp.strip()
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
        if not api_key:
            return {"error": "未配置 SEARCH_API_KEY 环境变量，无法调用 langsearch（找后端同学要密钥后写入 minicoze-ai 的启动环境再重试）"}
        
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


# ==================== 🔴 新增：计算器工具 ====================
class CalculatorTool(BaseTool):
    # 模型看到的完整工具名 = ${plugin.code}__${tool.code} = math_calculator__calculator。
    # 原来写成 math__calculator，与 plugin.code 拼起来会变成
    # math_calculator__math__calculator（同一个词重复），见 docs/46。
    name = "math_calculator__calculator"
    description = "四则运算与常用科学计算，支持表达式传入。"
    parameters = {
        "type": "object",
        "properties": {
            "expression": {"type": "string", "description": "数学表达式，例如 1+1"}
        },
        "required": ["expression"]
    }
    
    def invoke(self, args: Dict[str, Any]) -> Any:
        expression = args.get("expression", "")
        try:
            # 注意：eval 存在一定安全隐患，但在受控的测试/一期演示环境中可以使用。
            # 若要更安全，可使用 ast.literal_eval 或第三方数学解析库。
            result = eval(expression)
            return {"expression": expression, "result": result}
        except Exception as e:
            return {"error": f"计算失败: {str(e)}"}


# ==================== 🔴 新增：HTTP 请求工具 ====================
class HttpRequestTool(BaseTool):
    # 同 CalculatorTool：完整工具名 = http_request__request
    name = "http_request__request"
    description = "向指定地址发起一次 HTTP 请求，返回状态码与响应体，供 Agent 调用自建服务。"
    parameters = {
        "type": "object",
        "properties": {
            "url": {"type": "string", "description": "目标URL"},
            "method": {"type": "string", "enum": ["GET", "POST"], "description": "请求方法"}
        },
        "required": ["url"]
    }
    
    def invoke(self, args: Dict[str, Any]) -> Any:
        url = args.get("url")
        method = args.get("method", "GET").upper()
        try:
            if method == "GET":
                res = requests.get(url, timeout=5)
            else:
                res = requests.post(url, timeout=5)
            return {"status_code": res.status_code, "body": res.text[:500]}
        except Exception as e:
            return {"error": f"请求失败: {str(e)}"}


# 统一注册所有工具。
#
# 🔴 键必须与「Java 下发的完整工具名」${plugin.code}__${tool.code} 逐字一致：
#    chat_routes 组装 function schema 时用这个完整名。
#
# 🔴 同时注册一份**裸 tool.code** 别名：plugin_routes 的
#    POST /ai/tools/{tool_code}/invoke 收的是裸 code（Java 侧
#    PluginServiceImpl 拼的路径是 /ai/tools/{toolCode}/invoke），
#    与完整名不是同一个键。只留完整名会让核心 F 的调用 404。
#    两条路径指向同一个工具实例，不会出现两份状态。
_BASE_TOOLS = {
    "system__get_current_time": TimeTool(),
    "system__echo_text": EchoTool(),
    "weather__get_weather": WeatherTool(),
    "search__web_search": SearchTool(),
    "math_calculator__calculator": CalculatorTool(),
    "http_request__request": HttpRequestTool(),
}

AVAILABLE_TOOLS = {
    **_BASE_TOOLS,
    # 裸 tool.code 别名，供 /ai/tools/{tool_code}/invoke 使用
    **{full_name.split("__", 1)[1]: tool for full_name, tool in _BASE_TOOLS.items()},
}