package com.minicoze.server.dto;

import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 对话请求占位 DTO：仅用于参数绑定，本阶段不承载任何业务语义。
 * <p>命名遵循后端分层规范：dto 包下的类统一以 DTO 结尾（见 docs/08-后端分层目录与命名规范.md）。
 */
public class ChatRequestDTO {

    @Schema(description = "用户输入文本（占位）", example = "你好")
    private String message;

    @Schema(description = "会话标识（占位）", example = "s-001")
    private String sessionId;

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public String getSessionId() {
        return sessionId;
    }

    public void setSessionId(String sessionId) {
        this.sessionId = sessionId;
    }
}
