package com.minicoze.sdk.model.request;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * 运行入参，与后端 RunRequestDTO 镜像。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RunRequest(List<Message> messages) {

    /** 最常用的一行式构造：只发一条 user 消息 */
    public static RunRequest of(String userContent) {
        return new RunRequest(List.of(Message.user(userContent)));
    }
}
