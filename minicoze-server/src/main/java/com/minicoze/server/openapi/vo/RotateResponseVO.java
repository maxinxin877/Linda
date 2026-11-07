package com.minicoze.server.openapi.vo;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.time.LocalDateTime;

/**
 * 轮换api key的响应体
 * 不复用apikeyvo：本响应体多一个revokedOldAt,是本次展示的临时字段，不落库
 *
 */

public record RotateResponseVO(
        String id,
        String secret,
        String keyPrefix,
        @JsonFormat(pattern = "yyyy-MM-dd HH:mm:ss", timezone = "Asia/Shanghai")
        LocalDateTime revokedOldAt
) {

}
