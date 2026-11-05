package com.minicoze.sdk.model.request;

/**
 * 一条消息。role 目前只用到 user / assistant。
 */
public record Message(String role, String content) {

    public static Message user(String content) {
        return new Message("user", content);
    }
}
