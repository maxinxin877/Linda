package com.minicoze.server.openapi.dto;

/*
轮换api key 的请求体
 */
public record RotateRequestDTO(
        String reason
) {
}
