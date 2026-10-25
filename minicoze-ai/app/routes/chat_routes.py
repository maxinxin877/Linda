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

client = OpenAI(
    api_key=os.getenv("DEEPSEEK_API_KEY"),
    base_url=os.getenv("DEEPSEEK_BASE_URL", "https://dashscope.aliyuncs.com/compatible-mode/v1")
)
DEFAULT_MODEL = os.getenv("DEEPSEEK_MODEL", "deepseek-v4.1-flash")

class ChatRequest(BaseModel):
    message: str
    history: List[Dict[str, Any]] = []
    system_prompt: str = ""
    model: str = DEFAULT_MODEL

class ChatResponse(BaseModel):
    reply: str
    tool_used: str | None = None

@router.post("", response_model=ChatResponse)
def chat_with_tools(request: ChatRequest):
    print(f"👤 收到用户提问: {request.message}")
    print(f"🧠 接收到的 Model: {request.model}, SystemPrompt: {request.system_prompt}")
    
    tools = [tool.to_openai_schema() for tool in AVAILABLE_TOOLS.values()]
    
    messages = []
    if request.system_prompt:
        messages.append({"role": "system", "content": request.system_prompt})
    
    messages.extend(request.history)
    messages.append({'role': 'user', 'content': request.message})
    
    response = client.chat.completions.create(
        model=request.model,
        messages=messages,
        tools=tools,
        tool_choice="auto"
    )
    
    response_message = response.choices[0].message
    tool_used = None
    
    if response_message.tool_calls:
        tool_call = response_message.tool_calls[0]
        tool_name = tool_call.function.name
        tool_args = json.loads(tool_call.function.arguments)
        tool_used = tool_name
        
        print(f"🤖 模型决定调用工具: {tool_name}")
        
        
        if tool_name not in AVAILABLE_TOOLS:
            for key in AVAILABLE_TOOLS.keys():
                if key.endswith(f"__{tool_name}"):
                    tool_name = key
                    break
        
        if tool_name not in AVAILABLE_TOOLS:
            return ChatResponse(reply=f"系统错误：未找到工具 {tool_name}", tool_used=tool_name)
        
        tool_instance = AVAILABLE_TOOLS[tool_name]
        tool_result = tool_instance.invoke(tool_args)
        
        messages.append(response_message)
        messages.append({
            "role": "tool",
            "tool_call_id": tool_call.id,
            "content": json.dumps(tool_result, ensure_ascii=False)
        })
        
        second_response = client.chat.completions.create(
            model=request.model,
            messages=messages
        )
        final_reply = second_response.choices[0].message.content
    else:
        final_reply = response_message.content

    return ChatResponse(reply=final_reply, tool_used=tool_used)