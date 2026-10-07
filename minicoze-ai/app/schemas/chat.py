"""对话相关请求模型（占位，仅用于参数校验）。"""

from pydantic import BaseModel, Field


class ChatRequest(BaseModel):
    """对话入参占位。"""

    message: str = Field(default="", description="用户输入文本（占位）")
    session_id: str | None = Field(default=None, description="会话标识（占位）")
