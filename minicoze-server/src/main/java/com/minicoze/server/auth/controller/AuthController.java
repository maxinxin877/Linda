package com.minicoze.server.auth.controller;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.Result;
import com.minicoze.server.config.JwtProperties;
import com.minicoze.server.auth.dto.LoginRequestDTO;
import com.minicoze.server.security.JwtTokenProvider;
import com.minicoze.server.auth.vo.CurrentUserVO;
import com.minicoze.server.auth.vo.TokenVO;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;

/**
 * 认证占位接口：演示 JWT 签发与校验链路，**不含用户体系**（不查库、不校验口令、无刷新令牌）。
 * <p>接入真实登录时替换本类实现，并把 {@code /auth/login} 从白名单外的规则一并复核。
 */
@Tag(name = "认证（占位）", description = "JWT 鉴权骨架：占位登录签发令牌 + 受保护的当前用户接口")
@RestController
@RequestMapping("/auth")
public class AuthController {

    private final JwtTokenProvider tokenProvider;
    private final JwtProperties jwtProperties;
    private final String appEnv;

    public AuthController(JwtTokenProvider tokenProvider,
                          JwtProperties jwtProperties,
                          @Value("${minicoze.app-env:dev}") String appEnv) {
        this.tokenProvider = tokenProvider;
        this.jwtProperties = jwtProperties;
        this.appEnv = appEnv;
    }

    /** 占位登录：任意非空用户名/口令都签发令牌；生产环境（APP_ENV=prod）直接禁用 */
    @Operation(summary = "占位登录（签发 JWT）",
            description = "不校验口令、不查用户表；APP_ENV=prod 时返回 code 40300 并拒绝签发")
    @PostMapping("/login")
    public Result<TokenVO> login(@RequestBody @Valid LoginRequestDTO request) {
        if ("prod".equalsIgnoreCase(appEnv)) {
            return Result.fail(ErrorCode.FORBIDDEN.getCode(),
                    "占位登录接口在 APP_ENV=prod 下已禁用，请接入真实登录实现");
        }
        String token = tokenProvider.createToken(request.username(), List.of("ROLE_USER"));
        return Result.success(new TokenVO(token, jwtProperties.getPrefix(), tokenProvider.getExpireSeconds()));
    }

    /** 受保护接口：用于验证鉴权链路（不带令牌时由安全链返回 HTTP 401 + code 40100） */
    @Operation(summary = "当前登录用户（受保护）",
            description = "需携带 Authorization: Bearer <token>；未携带或令牌无效返回 HTTP 401 / code 40100")
    @GetMapping("/me")
    public Result<CurrentUserVO> me(Authentication authentication) {
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            return Result.fail(ErrorCode.UNAUTHORIZED);
        }
        List<String> authorities = authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .toList();
        return Result.success(new CurrentUserVO(authentication.getName(), authorities));
    }
}
