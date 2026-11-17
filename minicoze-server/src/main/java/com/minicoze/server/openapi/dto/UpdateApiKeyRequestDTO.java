package com.minicoze.server.openapi.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/*
修改api key的请求体

agentId 是 PATCH 语义：不传表示不改，传入则改绑到该智能体。
不支持「解除绑定回到不限」——要解除请删掉重建，避免一个 null 同时表达
「不改」和「清空」两种意思。
 */
public record UpdateApiKeyRequestDTO(
        @Size(max = 64, message = "key名称不能超过64个字符")
        String name,
        @Min(value = 1, message = "配额不能小于1")
        Integer qpsLimit,
        @Min(value = 1, message = "日配额不能小于1")
        Integer dailyLimit,
        //改绑的智能体ID，不传表示不改
        Long agentId) {

}
