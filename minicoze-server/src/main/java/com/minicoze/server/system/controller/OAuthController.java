package com.minicoze.server.controller;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.minicoze.server.common.Result;
import com.minicoze.server.entity.User;
import com.minicoze.server.security.CookieUtil;
import com.minicoze.server.security.JwtTokenProvider;
import com.minicoze.server.service.OAuthService;
import com.minicoze.server.service.UserService;
import com.minicoze.server.vo.CurrentUserVO;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletResponse;

/**
 * OAuth 2.0 回调接口。
 * <p>授权链接由前端构造（见 minicoze-web/src/utils/oauth.ts），后端仅处理回调换码。
 */
@Tag(name = "OAuth", description = "Google / GitHub OAuth 授权回调")
@RestController
@RequestMapping("/auth/oauth")
public class OAuthController {

    private final OAuthService oauthService;
    private final UserService userService;
    private final JwtTokenProvider tokenProvider;
    private final String appEnv;

    public OAuthController(OAuthService oauthService,
                           UserService userService,
                           JwtTokenProvider tokenProvider,
                           @Value("${minicoze.app-env:dev}") String appEnv) {
        this.oauthService = oauthService;
        this.userService = userService;
        this.tokenProvider = tokenProvider;
        this.appEnv = appEnv;
    }

    @Operation(summary = "OAuth 回调", description = "用授权码换取本地用户并下发 Cookie 令牌")
    @GetMapping("/callback")
    public Result<CurrentUserVO> callback(@RequestParam String provider,
                                          @RequestParam String code,
                                          @RequestParam String redirectUri,
                                          HttpServletResponse response) {
        User user = oauthService.login(provider, code, redirectUri);
        issueCookies(response, user.getId(), user.getUsername());
        return Result.success(userService.toCurrentUserVO(user));
    }

    @Operation(summary = "检查 OAuth 配置", description = "返回指定 provider 是否已在后端配置")
    @GetMapping("/{provider}/configured")
    public Result<Boolean> configured(@PathVariable String provider) {
        return Result.success(oauthService.isConfigured(provider));
    }

    private void issueCookies(HttpServletResponse response, Long userId, String username) {
        var roles = java.util.List.of("ROLE_USER");
        String accessToken = tokenProvider.createToken(userId, username, roles);
        String refreshToken = tokenProvider.createRefreshToken(userId, username, roles);
        boolean secure = "prod".equalsIgnoreCase(appEnv);
        CookieUtil.addCookie(response, CookieUtil.ACCESS_TOKEN_COOKIE, accessToken,
                (int) tokenProvider.getExpireSeconds(), secure);
        CookieUtil.addCookie(response, CookieUtil.REFRESH_TOKEN_COOKIE, refreshToken,
                (int) tokenProvider.getExpireSeconds() * 24, secure);
    }
}
