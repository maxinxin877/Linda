package com.minicoze.server.openapi;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.Result;
import com.minicoze.server.openapi.entity.ApiKey;
import com.minicoze.server.openapi.mapper.ApiKeyMapper;
import com.minicoze.server.openapi.util.ApiKeyUtil;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;

/**
 * API Key 域鉴权过滤器，见接口文档 §1.2、架构文档 §4.2 第 ② 步。
 *
 * <p>只拦 API Key 域：<code>/v1/agents/**</code>、<code>/v1/usage</code>。
 * 🔴 <b>绝不能用 <code>/api/v1/**</code> 一刀切</b>：会误伤 JWT 域的
 * <code>/api/v1/api-keys/**</code>（你自己刚写完的管理接口），
 * 以及核心 E 的 <code>/api/v1/conversations/**</code>、<code>/api/v1/traces/**</code>。
 *
 * <p>⚠️ <b>路径不含 context-path</b>：{@code context-path=/api} 已由容器剥离，
 * 这里写 <code>/v1/...</code> 即可；写 <code>/api/v1/...</code> 会永远匹配不上。
 *
 * <p>⚠️ <b>不声明为 Bean</b>：Filter 声明成 Bean 会被 Servlet 容器再注册一次，
 * 导致执行两遍。由 {@code OpenApiSecurityConfig} 手动 new（与 {@code JwtAuthenticationFilter} 同款）。
 *
 * <p>⚠️ <b>鉴权失败要自己写响应体</b>：过滤器在 DispatcherServlet 之前执行，
 * 抛 {@code BusinessException} 进不了 {@code GlobalExceptionHandler}，必须手写 JSON。
 */
public class ApiKeyAuthFilter extends OncePerRequestFilter {
    private static final Logger log = LoggerFactory.getLogger(ApiKeyAuthFilter.class);

    private static final String BEARER_PREFIX = "Bearer ";

    /**
     * 明文固定前缀，与 ApiKeyUtil.SECRET_PREFIX 一致
     */
    private static final String SECRET_PREFIX = "sk-";

    /**
     * sk- + 32 位随机 = 35
     */
    private static final int SECRET_LENGTH = SECRET_PREFIX.length() + 32;

    private static final String STATUS_ACTIVE = "active";

    /**
     * API Key 通道专用权限标记，仅用于区分来源，不参与接口级鉴权
     */
    private static final String ROLE_API_KEY = "ROLE_API_KEY";

    /**
     * last_used_at 节流窗口（分钟）：避免每个请求都写库
     */
    private static final long LAST_USED_THROTTLE_MINUTES = 5;

    private final ApiKeyMapper apiKeyMapper;
    private final ApiKeyUtil apiKeyUtil;
    private final ObjectMapper objectMapper;

    public ApiKeyAuthFilter(ApiKeyMapper apiKeyMapper,
                            ApiKeyUtil apiKeyUtil,
                            ObjectMapper objectMapper) {
        this.apiKeyMapper = apiKeyMapper;
        this.apiKeyUtil = apiKeyUtil;
        this.objectMapper = objectMapper;
    }

    //本过滤器归属的路径（不含context-path）,与与 OpenApiSecurityConfig#securityMatcher 保持一致，双保险。
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !(path.startsWith("/v1/agents") || "/v1/usage".equals(path));
    }


    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain) throws ServletException, IOException {
        // ① 取 Authorization 头
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || header.isBlank() || !header.startsWith(BEARER_PREFIX)) {
            refuse(response, ErrorCode.UNAUTHORIZED, "缺少 Authorization: Bearer sk-xxx 请求头");
            return;
        }

        // ② 剥前缀 + 格式校验（格式类问题一律 40100）
        String secret = header.substring(BEARER_PREFIX.length()).trim();
        if (!secret.startsWith(SECRET_PREFIX) || secret.length() != SECRET_LENGTH) {
            refuse(response, ErrorCode.UNAUTHORIZED, "API Key 格式不正确，应为 sk- 加 32 位字符");
            return;
        }

        // ③ 算哈希 → 按唯一索引查表（O(1)）
        //    ⚠️ 这里不能用 ApiKeyUtil.matches()：matches 是「明文 vs 已知哈希」的比对，
        //    而本场景是「只有明文、要去库里找」，必须用 hash 值当查询条件。
        ApiKey key = apiKeyMapper.selectOne(new LambdaQueryWrapper<ApiKey>()
                .eq(ApiKey::getKeyHash, apiKeyUtil.hash(secret)));

        // ④ 查不到 与 已撤销 返回同一个码：不泄露这把 Key 是否曾经存在过
        if (key == null || !STATUS_ACTIVE.equals(key.getStatus())) {
            refuse(response, ErrorCode.API_KEY_INVALID, "API Key 无效或已撤销");
            return;
        }

        // ⑤ 绑定身份，供后续限流 / 调用日志使用
        ApiKeyContext.bind(new ApiKeyContext.Identity(
                key.getId(),
                key.getUserId(),
                key.getKeyPrefix(),
                key.getQpsLimit(),
                key.getDailyLimit()));

        // ⑥ 建立 SecurityContext：本链是 anyRequest().authenticated()，
        //    不放这个，后面 AuthorizationFilter 会把合法请求拦成 401
        var authentication = new UsernamePasswordAuthenticationToken(
                String.valueOf(key.getUserId()), null,
                List.of(new SimpleGrantedAuthority(ROLE_API_KEY)));
        authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
        SecurityContextHolder.getContext().setAuthentication(authentication);

        try {
            touchLastUsed(key);
            filterChain.doFilter(request, response);
        } finally {
            // ⑦ 必须清理，否则线程复用会串身份
            ApiKeyContext.clear();
            SecurityContextHolder.clearContext();
        }
    }

    /**
     * 更新最后使用时间，节流：距上次更新不足 5 分钟则跳过。
     *
     * <p>这是每个 API 调用都要经过的热路径，无脑 UPDATE 等于把写压力翻倍。
     * 只用 UPDATE 不用 updateById：避免把整行回写（顺带覆盖 updated_at）。
     */
    private void touchLastUsed(ApiKey key) {
        LocalDateTime lastUsed = key.getLastUsedAt();
        if (lastUsed != null
                && lastUsed.isAfter(LocalDateTime.now().minusMinutes(LAST_USED_THROTTLE_MINUTES))) {
            return;
        }
        try {
            apiKeyMapper.update(null, new LambdaUpdateWrapper<ApiKey>()
                    .eq(ApiKey::getId, key.getId())
                    .set(ApiKey::getLastUsedAt, LocalDateTime.now()));
        } catch (Exception ex) {
            // 更新时间失败绝不能拦住请求：它只是统计信息
            log.warn("[api-key] update last_used_at failed, keyId={}, msg={}",
                    key.getId(), ex.getMessage());
        }
    }

    /**
     * 鉴权失败：HTTP 401 + 统一响应体
     */
    private void refuse(HttpServletResponse response, ErrorCode errorCode, String message)
            throws IOException {
        if (response.isCommitted()) {
            return;
        }
        log.debug("[api-key] rejected: code={} message={}", errorCode.getCode(), message);
        response.setStatus(HttpStatus.UNAUTHORIZED.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(
                objectMapper.writeValueAsString(Result.fail(errorCode.getCode(), message)));
    }
}
