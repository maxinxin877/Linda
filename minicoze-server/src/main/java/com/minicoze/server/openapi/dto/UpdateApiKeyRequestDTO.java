package com.minicoze.server.openapi.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/*
修改api key的请求体
 */
public record UpdateApiKeyRequestDTO(
        @Size(max = 64, message = "key名称不能超过64个字符")
        String name,
        @Min(value = 1, message = "配额不能小于1")
        Integer qpsLimit,
        @Min(value = 1, message = "日配额不能小于1")
        Integer dailyLimit) {

}
