package com.minicoze.server.auth.controller;

import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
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
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.config.JwtProperties;
import com.minicoze.server.auth.dto.ChangePasswordRequestDTO;
import com.minicoze.server.auth.dto.LoginRequestDTO;
import com.minicoze.server.auth.dto.RegisterRequestDTO;
import com.minicoze.server.auth.dto.UpdateProfileRequestDTO;
import com.minicoze.server.auth.entity.User;
import com.minicoze.server.security.CookieUtil;
import com.minicoze.server.security.CurrentUserHolder;
import com.minicoze.server.security.JwtTokenProvider;
import com.minicoze.server.security.LoginRateLimiter;
import com.minicoze.server.auth.service.UserService;
import com.minicoze.server.auth.vo.CurrentUserVO;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

/**
 * 认证接口：注册、登录、刷新、登出、当前用户。
 * 令牌通过 httpOnly Cookie 下发，前端 axios 开启 withCredentials 后自动携带。
 */
@Tag(name = "认证", description = "用户注册、登录、令牌刷新、登出、当前用户信息")
@RestController
@RequestMapping("/auth")
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    private final JwtTokenProvider tokenProvider;
    private final JwtProperties jwtProperties;
    private final UserService userService;
    private final LoginRateLimiter loginRateLimiter;
    private final String appEnv;

    public AuthController(JwtTokenProvider tokenProvider,
                          JwtProperties jwtProperties,
                          UserService userService,
                          LoginRateLimiter loginRateLimiter,
                          @Value("${minicoze.app-env:dev}") String appEnv) {
        this.tokenProvider = tokenProvider;
        this.jwtProperties = jwtProperties;
        this.userService = userService;
        this.loginRateLimiter = loginRateLimiter;
        this.appEnv = appEnv;
    }

    /** 用户注册 */
    @Operation(summary = "注册", description = "邮箱作为用户名注册，成功后下发 Cookie 令牌并返回当前用户")
    @PostMapping("/register")
    public Result<CurrentUserVO> register(@RequestBody @Valid RegisterRequestDTO request,
                                          HttpServletResponse response) {
        if (!request.getPassword().equals(request.getConfirmPassword())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "两次输入的密码不一致");
        }
        User user = userService.register(request.getEmail(), request.getEmail(), request.getPassword(), request.getNickname());
        issueCookies(response, user);
        return Result.success(userService.toCurrentUserVO(user));
    }

    /** 用户登录 */
    @Operation(summary = "登录", description = "校验邮箱/密码，成功后下发 Cookie 令牌并返回当前用户；同一 IP+账号连续失败过多返回 42900（HTTP 429）")
    @PostMapping("/login")
    public Result<CurrentUserVO> login(@RequestBody @Valid LoginRequestDTO request,
                                       HttpServletRequest httpRequest,
                                       HttpServletResponse response) {
        // 必须在校验口令之前消耗配额：密码错误时方法直接抛错走不到下面，
        // 若把 consume 放在 login 之后，攻击者的失败次数一次都记不上
        loginRateLimiter.consumeOrThrow(httpRequest, request.username());
        User user = userService.login(request.username(), request.password());
        loginRateLimiter.resetOnSuccess(httpRequest, request.username());
        issueCookies(response, user);
        return Result.success(userService.toCurrentUserVO(user));
    }

    /** 刷新访问令牌：从 httpOnly Cookie 读取 refresh_token */
    @Operation(summary = "刷新令牌", description = "读取 refresh_token Cookie，验证后重新下发 access_token Cookie")
    @PostMapping("/refresh")
    public Result<CurrentUserVO> refresh(HttpServletRequest request, HttpServletResponse response) {
        String refreshToken = CookieUtil.getCookieValue(request, CookieUtil.REFRESH_TOKEN_COOKIE);
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "刷新令牌不存在");
        }
        try {
            Claims claims = tokenProvider.parseClaims(refreshToken);
            if (!"refresh".equals(claims.get("type"))) {
                throw new JwtException("令牌类型不匹配");
            }
            Long userId = Long.valueOf(claims.getSubject());
            User user = userService.findById(userId);
            if (user == null) {
                throw new BusinessException(ErrorCode.UNAUTHORIZED);
            }
            // 抛 JwtException 复用下面的 catch：清 Cookie + 40100，即「强制重新登录」
            Long tokenVersion = claims.get("tv", Long.class);
            if (tokenVersion == null || !tokenVersion.equals(user.getTokenVersion())) {
                // 改密后 token_version 已自增，旧刷新令牌再也换不出新令牌（报告 P2 3.3）
                throw new JwtException("令牌版本已失效");
            }
            if (user.getRefreshJti() == null || !user.getRefreshJti().equals(claims.getId())) {
                // 库里只认最新那一张，被窃取而重放的旧刷新令牌直接作废（报告 P2 3.7）
                // 按最坏情况处置：正常用户不会重放旧令牌，一旦重放就说明这张令牌
                // 可能已泄露给第二个持有者，无法区分「被窃」与「第二台设备」，
                // 只能吊销全部令牌强制双方重新登录
                userService.revokeAllTokens(user.getId());
                log.warn("检测到刷新令牌重放，已吊销该用户全部令牌: userId={} replayedJti={}",
                        user.getId(), claims.getId());
                throw new JwtException("刷新令牌已轮换");
            }
            issueCookies(response, user);
            return Result.success(userService.toCurrentUserVO(user));
        } catch (JwtException | NumberFormatException ex) {
            // NumberFormatException 必须一起捕：sub 非数字时 Long.valueOf 会抛它
            boolean secure = "prod".equalsIgnoreCase(appEnv);
            CookieUtil.clearCookie(response, CookieUtil.ACCESS_TOKEN_COOKIE, secure);
            CookieUtil.clearCookie(response, CookieUtil.REFRESH_TOKEN_COOKIE, secure);
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "刷新令牌无效或已过期");
        }
    }

    /** 退出登录：吊销服务端令牌，再清除令牌 Cookie */
    @Operation(summary = "登出", description = "吊销该用户全部已签发令牌，并清除 access_token 与 refresh_token Cookie")
    @PostMapping("/logout")
    public Result<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        // 只清 Cookie 不构成「退出后失效」：浏览器上的凭据删掉了，被复制走的那份
        // 在剩余有效期内照样能直接打接口。必须吊销服务端这一份。
        //
        // 身份用 refresh_token 认，不用 access_token：access 2 小时就过期，而
        // 「access 已过期还点退出」恰恰是最常见的场景，认不出就没得吊销。
        // 本端点在免鉴权白名单里（见 application.yml 注释：要求鉴权会让过期后
        // 的退出被拦成 401，两个 httpOnly Cookie 反而一个都删不掉），所以只能
        // 尽力识别，不能取 CurrentUserHolder。
        String refreshToken = CookieUtil.getCookieValue(request, CookieUtil.REFRESH_TOKEN_COOKIE);
        if (refreshToken != null && !refreshToken.isBlank()) {
            try {
                Claims claims = tokenProvider.parseClaims(refreshToken);
                if ("refresh".equals(claims.get("type"))) {
                    userService.revokeAllTokens(Long.valueOf(claims.getSubject()));
                }
            } catch (JwtException | NumberFormatException ex) {
                // 令牌已过期或签名不对：认不出是谁就跳过吊销。不能因此让退出失败——
                // 用户要的是「我走了」，Cookie 必须清掉、必须返回成功。
                // 签名校验不过就走不到吊销，所以这里不存在被伪造令牌踢人的风险。
                log.debug("登出时无法从刷新令牌识别用户，仅清理 Cookie: {}", ex.getMessage());
            }
        }
        boolean secure = "prod".equalsIgnoreCase(appEnv);
        CookieUtil.clearCookie(response, CookieUtil.ACCESS_TOKEN_COOKIE, secure);
        CookieUtil.clearCookie(response, CookieUtil.REFRESH_TOKEN_COOKIE, secure);
        return Result.success(null);
    }

    /** 当前登录用户信息 */
    @Operation(summary = "当前登录用户", description = "需携带有效 access_token Cookie 或 Authorization 头")
    @GetMapping("/me")
    public Result<CurrentUserVO> me(Authentication authentication) {
        Long userId = CurrentUserHolder.requireUserId();
        User user = userService.findById(userId);
        if (user == null) {
            // 令牌没过期但账号已被删。必须抛出去而不是 return：直接 return 会被序列化成 HTTP 200，
            // 而前端只在 401 上触发刷新令牌与跳登录，200 会让用户卡在假登录态
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "用户不存在");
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
        Long userId = CurrentUserHolder.requireUserId();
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
            throw new BusinessException(ErrorCode.PARAM_INVALID, "两次输入的新密码不一致");
        }
        Long userId = CurrentUserHolder.requireUserId();
        userService.changePassword(userId, request.getOldPassword(), request.getNewPassword());
        return Result.success(null);
    }


    private List<String> authoritiesOf(Authentication authentication) {
        return authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .toList();
    }

    private void issueCookies(HttpServletResponse response, User user) {
        List<String> roles = List.of("ROLE_USER");
        // jti 每张都是新的，库里只保留最新那一张：用过的旧刷新令牌立刻作废（报告 P2 3.7）
        String jti = UUID.randomUUID().toString().replace("-", "");
        long tokenVersion = user.getTokenVersion() == null ? 0L : user.getTokenVersion();
        String accessToken = tokenProvider.createToken(user.getId(), roles, tokenVersion);
        String refreshToken = tokenProvider.createRefreshToken(user.getId(), roles, tokenVersion, jti);
        userService.saveRefreshJti(user.getId(), jti);
        boolean secure = "prod".equalsIgnoreCase(appEnv);
        CookieUtil.addCookie(response, CookieUtil.ACCESS_TOKEN_COOKIE, accessToken,
                (int) jwtProperties.getExpireSeconds(), secure);
        CookieUtil.addCookie(response, CookieUtil.REFRESH_TOKEN_COOKIE, refreshToken,
                (int) jwtProperties.getExpireSeconds() * 24, secure);
    }
}
