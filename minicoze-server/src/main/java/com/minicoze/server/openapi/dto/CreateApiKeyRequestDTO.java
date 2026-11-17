package com.minicoze.server.openapi.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 创建 API Key 的请求体，见接口文档 §3.2。
 *
 * {@code qpsLimit} / {@code dailyLimit} 传 null 时由数据库默认值兜底（10 / 1000），
 * 此处只校验下限，不在这里写默认值 —— 避免代码和 DDL 两处维护同一个数字，
 * 将来改配额默认值只改一处即可。
 *
 * {@code agentId} 是绑定的已发布智能体 ID：传了就只有这把 Key 能调它，
 * 调用地址也不用再拼 ID（POST /v1/agents/run）；不传表示不限定，
 * 此时只能走带 ID 的地址（POST /v1/agents/{agentId}/run）。
 */

//前端创建api时发来的请求体
/*
{
  "name": "生产环境专用",
  "qpsLimit": 10,
  "dailyLimit": 1000,
  "agentId": 2117296136080928770
}
 */
public record CreateApiKeyRequestDTO(
        @NotBlank(message = "key名称不能为空")
        @Size(max = 64, message = "key名称不能超过64字符")
        String name,
        //限速配额，不传默认数据库10
        @Min(value = 1, message = "配额不能小于1")
        Integer qpsLimit,
        //日配额不传默认数据库的1000
        @Min(value = 1, message = "日配额不能小于1")
        Integer dailyLimit,
        //绑定的已发布智能体ID，不传表示不限定
        Long agentId
) {

}
