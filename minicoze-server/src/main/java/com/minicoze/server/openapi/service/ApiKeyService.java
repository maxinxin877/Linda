package com.minicoze.server.openapi.service;

import com.minicoze.server.openapi.dto.CreateApiKeyRequestDTO;
import com.minicoze.server.openapi.dto.PageRequestDTO;
import com.minicoze.server.openapi.dto.UpdateApiKeyRequestDTO;
import com.minicoze.server.openapi.vo.ApiKeyVO;
import com.minicoze.server.openapi.vo.PageResponseVO;
import com.minicoze.server.openapi.vo.RotateResponseVO;

/**
 * API Key 管理服务，对应接口文档 §3.1 ~ §3.6。
 *
 * <p>约定：所有方法第一个参数都是 userId，由 Controller 用
 * {@code CurrentUserHolder.requireUserId()} 取出后传入，
 * Service 不碰 SecurityContext，也不接收 HttpServletRequest。
 */

public interface ApiKeyService {

    //分页查询当前用户的key，脱敏，不返回明文
    PageResponseVO<ApiKeyVO> list(Long userId, PageRequestDTO pageReq);

    //创建一个key，返回的secret是明文，只出现一次
    ApiKeyVO create(Long userId, CreateApiKeyRequestDTO dto, String idempotencyKey);

    //详情，脱敏，已经撤销的key不返回明文
    ApiKeyVO detail(Long userId, Long id);

    //改名/改配额，patch语义
    ApiKeyVO update(Long userId, Long id, UpdateApiKeyRequestDTO dto);

    //撤销
    void revoke(Long userId, Long id);

    //轮换：生成新明文并覆盖哈希，返回的secret是新明文（已经撤销的key不允许轮换）
    RotateResponseVO rotate(Long userId, Long id, String reason);
}