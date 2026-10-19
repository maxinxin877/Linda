package com.minicoze.server.controller;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.Result;
import com.minicoze.server.common.ResultException;
import com.minicoze.server.config.JwtProperties;
import com.minicoze.server.dto.ChangePasswordRequestDTO;
import com.minicoze.server.dto.LoginRequestDTO;
import com.minicoze.server.dto.RegisterRequestDTO;
import com.minicoze.server.dto.UpdateProfileRequestDTO;
import com.minicoze.server.entity.User;
import com.minicoze.server.security.CookieUtil;
import com.minicoze.server.security.JwtTokenProvider;
import com.minicoze.server.service.UserService;
import com.minicoze.server.vo.CurrentUserVO;
import com.minicoze.server.vo.TokenVO;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

/**
 * 认证接口：注册、登录、刷新、登出、当前用户。
 * <p>令牌通过 httpOnly Cookie 下发，前端 axios 开启 withCredentials 后自动携带。
 */
@Tag(name = "认证", description = "用户注册、登录、令牌刷新、登出、当前用户信息")
@RestController
@RequestMapping("/auth")
public class AuthController {

    private final JwtTokenProvider tokenProvider;
    private final JwtProperties jwtProperties;
    private final UserService userService;
    private final String appEnv;

    public AuthController(JwtTokenProvider tokenProvider,
                          JwtProperties jwtProperties,
                          UserService userService,
                          @Value("${minicoze.app-env:dev}") String appEnv) {
        this.tokenProvider = tokenProvider;
        this.jwtProperties = jwtProperties;
        this.userService = userService;
        this.appEnv = appEnv;
    }

    /** 用户注册 */
    @Operation(summary = "注册", description = "邮箱作为用户名注册，成功后下发 Cookie 令牌并返回当前用户")
    @PostMapping("/register")
    public Result<CurrentUserVO> register(@RequestBody @Valid RegisterRequestDTO request,
                                          HttpServletResponse response) {
        if (!request.getPassword().equals(request.getConfirmPassword())) {
            throw new ResultException(ErrorCode.PARAM_INVALID, "两次输入的密码不一致");
        }
        User user = userService.register(request.getEmail(), request.getEmail(), request.getPassword(), request.getNickname());
        issueCookies(response, user.getId(), user.getUsername());
        return Result.success(userService.toCurrentUserVO(user));
    }

    /** 用户登录 */
    @Operation(summary = "登录", description = "校验邮箱/密码，成功后下发 Cookie 令牌并返回当前用户")
    @PostMapping("/login")
    public Result<CurrentUserVO> login(@RequestBody @Valid LoginRequestDTO request,
                                       HttpServletResponse response) {
        User user = userService.login(request.username(), request.password());
        issueCookies(response, user.getId(), user.getUsername());
        return Result.success(userService.toCurrentUserVO(user));
    }

    /** 刷新访问令牌：从 httpOnly Cookie 读取 refresh_token */
    @Operation(summary = "刷新令牌", description = "读取 refresh_token Cookie，验证后重新下发 access_token Cookie")
    @PostMapping("/refresh")
    public Result<CurrentUserVO> refresh(HttpServletRequest request, HttpServletResponse response) {
        String refreshToken = CookieUtil.getCookieValue(request, CookieUtil.REFRESH_TOKEN_COOKIE);
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new ResultException(ErrorCode.UNAUTHORIZED, "刷新令牌不存在");
        }
        try {
            Claims claims = tokenProvider.parseClaims(refreshToken);
            if (!"refresh".equals(claims.get("type"))) {
                throw new JwtException("令牌类型不匹配");
            }
            Long userId = Long.valueOf(claims.getSubject());
            User user = userService.findById(userId);
            if (user == null) {
                throw new ResultException(ErrorCode.UNAUTHORIZED);
            }
            issueCookies(response, user.getId(), user.getUsername());
            return Result.success(userService.toCurrentUserVO(user));
        } catch (JwtException ex) {
            boolean secure = "prod".equalsIgnoreCase(appEnv);
            CookieUtil.clearCookie(response, CookieUtil.ACCESS_TOKEN_COOKIE, secure);
            CookieUtil.clearCookie(response, CookieUtil.REFRESH_TOKEN_COOKIE, secure);
            throw new ResultException(ErrorCode.UNAUTHORIZED, "刷新令牌无效或已过期");
        }
    }

    /** 退出登录：清除令牌 Cookie */
    @Operation(summary = "登出", description = "清除 access_token 与 refresh_token Cookie")
    @PostMapping("/logout")
    public Result<Void> logout(HttpServletResponse response) {
        boolean secure = "prod".equalsIgnoreCase(appEnv);
        CookieUtil.clearCookie(response, CookieUtil.ACCESS_TOKEN_COOKIE, secure);
        CookieUtil.clearCookie(response, CookieUtil.REFRESH_TOKEN_COOKIE, secure);
        return Result.success(null);
    }

    /** 当前登录用户信息 */
    @Operation(summary = "当前登录用户", description = "需携带有效 access_token Cookie 或 Authorization 头")
    @GetMapping("/me")
    public Result<CurrentUserVO> me(Authentication authentication) {
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            return Result.fail(ErrorCode.UNAUTHORIZED);
        }
        Long userId = Long.valueOf(authentication.getName());
        User user = userService.findById(userId);
        if (user == null) {
            return Result.fail(ErrorCode.UNAUTHORIZED);
        }
        CurrentUserVO vo = userService.toCurrentUserVO(user);
        vo.setAuthorities(authoritiesOf(authentication));
        return Result.success(vo);
    }

    /** 更新当前登录用户信息（昵称、头像等） */
    @Operation(summary = "更新当前用户信息", description = "需登录，更新昵称/头像后返回最新用户信息")
    @PutMapping("/me")
    public Result<CurrentUserVO> updateProfile(@RequestBody @Valid UpdateProfileRequestDTO request,
                                                Authentication authentication) {
        Long userId = requireUserId(authentication);
        User user = userService.updateProfile(userId, request.getNickname(), request.getAvatar());
        CurrentUserVO vo = userService.toCurrentUserVO(user);
        vo.setAuthorities(authoritiesOf(authentication));
        return Result.success(vo);
    }

    /** 修改当前登录用户密码 */
    @Operation(summary = "修改密码", description = "需登录，验证旧密码后更新为新密码")
    @PostMapping("/change-password")
    public Result<Void> changePassword(@RequestBody @Valid ChangePasswordRequestDTO request,
                                       Authentication authentication) {
        if (!request.getNewPassword().equals(request.getConfirmPassword())) {
            throw new ResultException(ErrorCode.PARAM_INVALID, "两次输入的新密码不一致");
        }
        Long userId = requireUserId(authentication);
        userService.changePassword(userId, request.getOldPassword(), request.getNewPassword());
        return Result.success(null);
    }

    private Long requireUserId(Authentication authentication) {
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            throw new ResultException(ErrorCode.UNAUTHORIZED);
        }
        return Long.valueOf(authentication.getName());
    }

    private List<String> authoritiesOf(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .toList();
    }

    private void issueCookies(HttpServletResponse response, Long userId, String username) {
        List<String> roles = List.of("ROLE_USER");
        String accessToken = tokenProvider.createToken(userId, username, roles);
        String refreshToken = tokenProvider.createRefreshToken(userId, username, roles);
        boolean secure = "prod".equalsIgnoreCase(appEnv);
        CookieUtil.addCookie(response, CookieUtil.ACCESS_TOKEN_COOKIE, accessToken,
                (int) jwtProperties.getExpireSeconds(), secure);
        CookieUtil.addCookie(response, CookieUtil.REFRESH_TOKEN_COOKIE, refreshToken,
                (int) jwtProperties.getExpireSeconds() * 24, secure);
    }
}
