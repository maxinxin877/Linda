from fastapi import APIRouter
from pydantic import BaseModel
from typing import List, Dict, Any
import json
import os
from openai import OpenAI
from dotenv import load_dotenv
from app.agent.plugin_tools import AVAILABLE_TOOLS

load_dotenv()

router = APIRouter(prefix="/chat", tags=["AI 对话"])

DEFAULT_MODEL = os.getenv("DEEPSEEK_MODEL", "deepseek-v4.1-flash")

client = OpenAI(
    api_key=os.getenv("DEEPSEEK_API_KEY"),
    base_url=os.getenv("DEEPSEEK_BASE_URL", "https://dashscope.aliyuncs.com/compatible-mode/v1")
)
DEEPSEEK_MODEL = os.getenv("DEEPSEEK_MODEL", "deepseek-v4.1-flash")

# 定义请求体
class ChatRequest(BaseModel):
    message: str   
    history: List[Dict[str, Any]] = [] # 支持多轮对话
    system_prompt: str = " "
    model: str = DEFAULT_MODEL
# 定义响应体
class ChatResponse(BaseModel):
    reply: str
    tool_used: str | None = None

@router.post("", response_model=ChatResponse)
def chat_with_tools(request: ChatRequest):
    print(f"👤 收到用户提问: {request.message}")
    print(f"🧠 接收到的 Model: {request.model}, SystemPrompt: {request.system_prompt}")
    tools = [tool.to_openai_schema() for tool in AVAILABLE_TOOLS.values()]
    
    # 组装历史消息和系统提示词
    messages = []
    if request.system_prompt:
        messages.append({"role": "system", "content": request.system_prompt})
    
    messages.extend(request.history)
    messages.append({'role': 'user', 'content': request.message}) 
    
    # 第一次请求模型
    response = client.chat.completions.create(
        model=DEEPSEEK_MODEL,
        messages=messages,
        tools=tools,
        tool_choice="auto"
    )
    
    response_message = response.choices[0].message
    tool_used = None
    
    # 如果决定调工具
    if response_message.tool_calls:
        tool_call = response_message.tool_calls[0]
        tool_name = tool_call.function.name
        tool_args = json.loads(tool_call.function.arguments)
        tool_used = tool_name
        
        print(f"🤖 模型决定调用工具: {tool_name}")
        
        # 执行工具
        tool_instance = AVAILABLE_TOOLS[tool_name]
        tool_result = tool_instance.invoke(tool_args)
        
        # 回灌结果
        messages.append(response_message)
        messages.append({
            "role": "tool",
            "tool_call_id": tool_call.id,
            "content": json.dumps(tool_result, ensure_ascii=False)
        })
        
        # 第二次请求模型生成最终回复
        second_response = client.chat.completions.create(
            model=DEEPSEEK_MODEL,
            messages=messages
        )
        final_reply = second_response.choices[0].message.content
    else:
        final_reply = response_message.content

    return ChatResponse(reply=final_reply, tool_used=tool_used)