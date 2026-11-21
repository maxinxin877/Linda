from abc import ABC, abstractmethod
from typing import Dict, Any
import ast
import datetime
import requests
import os
from dotenv import load_dotenv

load_dotenv()

#: 内置工具发外部请求用的会话。
#:
#: ``trust_env = False`` 是硬要求（与 ``core/http_pool.py`` 同一条理由）：
#: 本机与 CI 常注入 HTTP_PROXY/HTTPS_PROXY，requests 默认会读环境代理，
#: 于是请求被转发到代理上——表现为超时或连到错误的目标，且很难从日志看出来。
#:
#: 复用同一个 Session 而不是每次 requests.get：保留连接池，
#: 天气/搜索/HTTP 请求工具连续调用时省掉重复的 TCP+TLS 握手。
_http = requests.Session()
_http.trust_env = False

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
            response = _http.get(url, timeout=15)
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
            
            response = _http.post(url, json=payload, headers=headers, timeout=10)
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


# ==================== 计算器工具 ====================
#: 计算器允许的 AST 节点白名单。
#:
#: 为什么要白名单而不是黑名单：eval 的逃逸手法无穷（属性链、下划线魔术方法、
#: 生成器表达式、f-string 等），黑名单永远漏。这里只放行"算术"必需的节点，
#: 其余一律拒绝 —— 包括 Attribute / Call / Import / Lambda / Comprehension。
#:
#: 曾经用裸 eval 执行模型产出的表达式，实测 __import__('sys') 可直接返回结果。
#: 表达式来自模型的 function-calling 参数，而模型参数可被用户输入影响，
#: 等于把「提示注入 → 任意代码执行」整条链路打开。
_ALLOWED_ARITHMETIC_NODES = (
    ast.Expression,   # 顶层容器
    ast.BinOp, ast.UnaryOp, ast.Constant,
    ast.Add, ast.Sub, ast.Mult, ast.Div, ast.FloorDiv, ast.Mod, ast.Pow,
    ast.USub, ast.UAdd,
    ast.Compare, ast.Lt, ast.LtE, ast.Gt, ast.GtE, ast.Eq, ast.NotEq,
    ast.BoolOp, ast.And, ast.Or, ast.Not,
)


def _safe_arithmetic_eval(expression: str) -> Any:
    """只计算算术表达式，拒绝一切属性访问、函数调用与导入。

    Raises:
        ValueError: 表达式语法错误，或包含白名单之外的语法结构
    """
    if not expression or not expression.strip():
        raise ValueError("表达式为空")
    # 长度上限：正常算式用不到这么长，防超长表达式拖慢解析
    if len(expression) > 200:
        raise ValueError("表达式过长（上限 200 字符）")
    try:
        tree = ast.parse(expression, mode="eval")
    except SyntaxError as exc:
        raise ValueError(f"表达式语法错误: {exc.msg}") from exc

    for node in ast.walk(tree):
        if not isinstance(node, _ALLOWED_ARITHMETIC_NODES):
            raise ValueError(
                f"表达式包含不支持的语法: {type(node).__name__}（只允许算术运算）")

    return eval(compile(tree, "<calculator>", "eval"), {"__builtins__": {}}, {})


class CalculatorTool(BaseTool):
    # Tool.name 是裸 tool.code（与 plugin_tool.code 一致）。
    # 与核心 F 对齐：plugin.code 用 math_calculator，tool.code 保持 math__calculator，
    # 模型看到的完整名 = math_calculator__math__calculator。
    name = "math__calculator"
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
            result = _safe_arithmetic_eval(expression)
            return {"expression": expression, "result": result}
        except Exception as e:
            return {"error": f"计算失败: {str(e)}"}


# ==================== 🔴 新增：HTTP 请求工具 ====================
class HttpRequestTool(BaseTool):
    # 同 CalculatorTool：tool.code 保持 http__request，
    # 完整名 = http_request__http__request
    name = "http__request"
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
                res = _http.get(url, timeout=5)
            else:
                res = _http.post(url, timeout=5)
            return {"status_code": res.status_code, "body": res.text[:500]}
        except Exception as e:
            return {"error": f"请求失败: {str(e)}"}


# 统一注册所有工具。
#
# 🔴 键必须与「Java 下发的完整工具名」plugin.code 两下划线 tool.code 逐字一致：
#    chat_routes 组装 function schema 时用这个完整名。
#
# 约定（docs/46 最终方案，2026-11-18 落地）：plugin.code 与 tool.code 都不含 __，
# 所以完整名里 plugin.code 只出现一次，形态是 system__get_current_time。
#
# 曾经这里写的是双前缀（system__system__get_current_time），那是错的：
#    V1.5.6 已把 plugin_tool.code 改成裸名（get_current_time），
#    于是 Java 拼出的完整名就是 system__get_current_time。
#    这里若还留着双前缀键，chat_routes 会让模型看到一份「数据里不存在」的工具名。
_BASE_TOOLS = {
    "system__get_current_time": TimeTool(),
    "system__echo_text": EchoTool(),
    "weather__get_weather": WeatherTool(),
    "search__web_search": SearchTool(),
    "math_calculator__calculator": CalculatorTool(),
    "http_request__request": HttpRequestTool(),
}

# 裸 tool.code -> 工具实例。直接手写而不是从完整名切：
# 只保留这一份，是因为改造后 plugin_tool.code 就是裸名，
# /ai/tools/{tool_code}/invoke 与完整名两条路径可以共用同一个实例表。
_BARE_TOOLS = {
    "get_current_time": _BASE_TOOLS["system__get_current_time"],
    "echo_text": _BASE_TOOLS["system__echo_text"],
    "get_weather": _BASE_TOOLS["weather__get_weather"],
    "web_search": _BASE_TOOLS["search__web_search"],
    "calculator": _BASE_TOOLS["math_calculator__calculator"],
    "request": _BASE_TOOLS["http_request__request"],
}

AVAILABLE_TOOLS = {
    **_BASE_TOOLS,
    # 裸 tool.code 别名，供 /ai/tools/{tool_code}/invoke 使用
    **_BARE_TOOLS,
}