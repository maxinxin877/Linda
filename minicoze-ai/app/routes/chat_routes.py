from fastapi import APIRouter, HTTPException
from pydantic import BaseModel
from typing import List, Dict, Any
import json
import os
from openai import OpenAI
from dotenv import load_dotenv
from app.agent.plugin_tools import AVAILABLE_TOOLS

load_dotenv()

router = APIRouter(prefix="/chat", tags=["AI 对话"])

#: 环境变量兜底客户端。
#:
#: 现在凭据由 Java 侧按请求下发（见 ChatRequest.base_url / api_key），
#: 这里只保留「请求没带凭据时」的兜底通道：
#: - 仍然不能做成启动期强依赖，缺 key 只在真正调用时报 503
#: - 一旦下发凭据成为常态，这条兜底可以删掉
_fallback_client: OpenAI | None = None


def _get_fallback_client() -> OpenAI:
    global _fallback_client
    if _fallback_client is None:
        api_key = os.getenv("DEEPSEEK_API_KEY")
        if not api_key:
            raise HTTPException(status_code=503,
                                detail="请求未携带模型凭据，且 DEEPSEEK_API_KEY 未配置，/ai/chat 不可用")
        _fallback_client = OpenAI(
            api_key=api_key,
            base_url=os.getenv("DEEPSEEK_BASE_URL",
                              "https://dashscope.aliyuncs.com/compatible-mode/v1"),
        )
    return _fallback_client


DEFAULT_MODEL = os.getenv("DEEPSEEK_MODEL", "deepseek-v4.1-flash")

#: 一次对话里允许的最多工具调用轮数。
#:
#: 1 轮不够：模型常见「先搜再算」两段式。但也不能给太大 ——
#: 每轮都是一次真实模型调用，模型陷入循环时会持续烧 token。
#: 3 轮覆盖绝大多数真实场景，用尽后强制让模型直接作答。
MAX_TOOL_ROUNDS = 3


class ChatRequest(BaseModel):
    message: str
    history: List[Dict[str, Any]] = []
    system_prompt: str = ""
    model: str = DEFAULT_MODEL
    #: 上游 API 根地址，由 Java 从模型配置下发。
    #: 🔴 不设默认值：缺了就报错，绝不回落到某个服务商地址 ——
    #: 回落会把 key 打到错误的服务商上，比直接失败更难排查。
    base_url: str | None = None
    #: 明文 API Key，由 Java 从模型配置下发。
    #: 🔴 绝不打印、绝不写日志、绝不落库。
    api_key: str | None = None
    #: 是否允许注入内置工具 schema，默认关闭。
    #:
    #: 工作流 LLM 节点是「纯提示词补全」场景：调用方只想要一段按 prompt
    #: 生成的内容。无条件挂上全部工具 schema 有两个实测副作用：
    #: 1. 工具定义本身要计费（6 个工具 schema 约 500 prompt tokens，
    #:    同一句话从 26 token 涨到 550 token，约 21 倍）；
    #: 2. 模型会被工具列表带偏角色 —— 传「你是翻译助手」的 system prompt
    #:    时不再翻译，而是回一句工具助手式的寒暄。
    #: 所以只有确实需要工具的场景才显式传 ``enable_tools=true``。
    enable_tools: bool = False


class ChatResponse(BaseModel):
    reply: str
    tool_used: str | None = None

    # 本次请求的 token 用量：多轮工具调用逐轮累加。
    # Java 侧（LlmNodeExecutor）把它写进节点输出，最终汇总到 workflow_run 的统计列。
    # 缺省 0 而不是 None：前端展示"0 token"比展示空更明确。
    prompt_tokens: int = 0
    completion_tokens: int = 0
    total_tokens: int = 0
    model_calls: int = 0


def _accumulate_usage(response: Any, totals: dict) -> None:
    """把一次模型调用的 usage 累加进 totals（原地修改）。

    为什么要逐轮累加：多轮工具调用里每一轮都是独立的一次计费调用，
    只取最后一轮会严重低估消耗；上游没回 usage 时只累加调用次数，不能把统计清零。
    """
    totals["model_calls"] += 1

    usage = getattr(response, "usage", None)

    def pick(name: str) -> int:
        value = getattr(usage, name, None)
        if value is None and isinstance(usage, dict):
            value = usage.get(name)
        try:
            return int(value or 0)
        except (TypeError, ValueError):
            return 0

    totals["prompt_tokens"] += pick("prompt_tokens")
    totals["completion_tokens"] += pick("completion_tokens")
    totals["total_tokens"] += pick("total_tokens")


def _build_client(request: "ChatRequest") -> OpenAI:
    """按请求下发凭据建客户端；没下发才走环境变量兜底。

    每次请求新建一个 OpenAI 实例：不同节点可能选不同服务商，
    缓存客户端会串号（A 节点的 key 打到 B 节点的 base_url 上）。
    OpenAI 客户端本身很轻，不做连接池复用也不会有性能问题。
    """
    if request.api_key:
        if not request.base_url:
            raise HTTPException(
                status_code=400,
                detail="请求携带了 api_key 但缺少 base_url，拒绝回落默认地址")
        return OpenAI(api_key=request.api_key, base_url=request.base_url)
    return _get_fallback_client()


@router.post("", response_model=ChatResponse)
def chat_with_tools(request: ChatRequest):
    # 🔴 这里只打印不含凭据的字段。api_key / base_url 一律不进日志。
    print(f"👤 收到用户提问: {request.message}")
    print(f"🧠 接收到的 Model: {request.model}, SystemPrompt: {request.system_prompt}")

    client = _build_client(request)

    # 工具 schema 只在调用方显式开启时才注入。
    # 注意用「空列表 + 不传 tools 参数」而不是传 tools=[]：部分服务商
    # 对空数组会报 400，缺省不传才是合法的「无工具」请求。
    tools = [tool.to_openai_schema() for tool in AVAILABLE_TOOLS.values()] if request.enable_tools else []

    messages = []
    if request.system_prompt:
        messages.append({"role": "system", "content": request.system_prompt})
    
    messages.extend(request.history)
    messages.append({'role': 'user', 'content': request.message})
    
    used_names: list[str] = []

    # 本次请求的 token 汇总（含多轮工具调用），最终随响应回给 Java
    usage_totals = {"prompt_tokens": 0, "completion_tokens": 0, "total_tokens": 0, "model_calls": 0}

    def tool_used() -> str | None:
        return ",".join(used_names) if used_names else None

    def call_model(tool_choice: str | None = None):
        payload: dict[str, Any] = {"model": request.model, "messages": messages}
        if tools:
            payload["tools"] = tools
        if tools and tool_choice:
            payload["tool_choice"] = tool_choice
        response = client.chat.completions.create(**payload)
        _accumulate_usage(response, usage_totals)
        return response.choices[0].message

    # 多轮工具调用。
    #
    # 轮数语义：MAX_TOOL_ROUNDS 是「最多回填几轮工具结果」。
    # 循环体一次做完一轮：先把这次的 tool_calls 全部回填成 tool 消息，
    # 再续问一次模型；续问拿到的是下一轮该处理的内容。
    # 循环走满 MAX_TOOL_ROUNDS 轮后不再续问，统一在循环外用
    # tool_choice="none" 要一次结论，因此模型总调用次数恰好是
    # MAX_TOOL_ROUNDS + 1，既不会多发请求，也不会死循环。
    #
    # 注意循环上限就是 MAX_TOOL_ROUNDS，不能再 +1：多给一轮会让
    # 「最后一轮之后的续问」提前消费掉收尾响应，收尾请求反而不执行。
    response_message = call_model("auto")

    # 未开启工具：一次成型的纯补全，直接返回。
    # 既不走工具回填循环，也不多发一次 tool_choice="none" 的收尾请求。
    if not tools:
        return ChatResponse(reply=response_message.content, **usage_totals)

    for round_index in range(MAX_TOOL_ROUNDS):
        tool_calls = response_message.tool_calls or []

        # 模型不再要工具，这就是最终答案
        if not tool_calls:
            return ChatResponse(reply=response_message.content, tool_used=tool_used(), **usage_totals)

        # OpenAI 协议要求 assistant 消息里出现的每一个 tool_call_id，
        # 后面都必须跟一条对应的 tool 消息，否则下一次请求直接 400：
        # insufficient tool messages following tool_calls message。
        # 所以先挂 assistant 消息，再把每个 tool_call 都回填一条结果。
        messages.append(response_message)
        for tool_call in tool_calls:
            messages.append(_run_tool_call(tool_call, used_names))

        # 最后一轮回填完不再续问，交给下面的收尾请求统一要结论，
        # 否则会和收尾请求重复多调一次模型。
        if round_index == MAX_TOOL_ROUNDS - 1:
            print(f"工具调用达到上限 {MAX_TOOL_ROUNDS} 轮，强制收尾")
            break

        response_message = call_model("auto")

    # tool 消息已全部补齐，只差模型给结论。用 tool_choice="none"
    # 明确禁止再调工具，避免它又提出新的调用。
    final_message = call_model("none")
    return ChatResponse(reply=final_message.content, tool_used=tool_used(), **usage_totals)


def _run_tool_call(tool_call, used_names: list[str]) -> dict:
    """执行一次工具调用，返回要回填进 messages 的 tool 消息。

    任何失败（工具不存在、参数不是 JSON、工具自己抛异常）都转成一条正常的
    tool 消息回给模型，而不是中断整轮对话 —— OpenAI 要求每个 tool_call_id
    都必须有响应，缺一条整个请求就 400。
    """
    raw_name = tool_call.function.name
    tool_name = _resolve_tool_name(raw_name)
    used_names.append(tool_name or raw_name)

    if tool_name is None:
        return {
            "role": "tool",
            "tool_call_id": tool_call.id,
            "content": json.dumps({"error": f"未找到工具 {raw_name}"}, ensure_ascii=False),
        }

    try:
        tool_args = json.loads(tool_call.function.arguments or "{}")
    except json.JSONDecodeError:
        return {
            "role": "tool",
            "tool_call_id": tool_call.id,
            "content": json.dumps({"error": "工具参数不是合法 JSON"}, ensure_ascii=False),
        }

    print(f"🤖 模型决定调用工具: {tool_name}")
    try:
        tool_result = AVAILABLE_TOOLS[tool_name].invoke(tool_args)
    except Exception as exc:  # noqa: BLE001
        tool_result = {"error": f"工具执行失败: {exc}"}

    return {
        "role": "tool",
        "tool_call_id": tool_call.id,
        "content": json.dumps(tool_result, ensure_ascii=False),
    }


def _resolve_tool_name(raw_name: str) -> str | None:
    """把模型返回的工具名解析成 AVAILABLE_TOOLS 里的键。

    模型可能只返回函数名后半段（如 ``web_search`` 而不是
    ``search__web_search``），这里按 ``__`` 后缀匹配兜一次。
    """
    if raw_name in AVAILABLE_TOOLS:
        return raw_name
    for key in AVAILABLE_TOOLS:
        if key.endswith(f"__{raw_name}"):
            return key
    return None