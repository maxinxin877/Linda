package com.minicoze.server.auth.service;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.config.OAuthProperties;
import com.minicoze.server.auth.entity.User;

/**
 * OAuth 2.0 授权码流程服务：Google / GitHub。
 */
@Service
public class OAuthService {

    private static final Logger log = LoggerFactory.getLogger(OAuthService.class);

    private final OAuthProperties oauthProperties;
    private final UserService userService;
    private final RestClient restClient;

    public OAuthService(OAuthProperties oauthProperties,
                        UserService userService,
                        RestClient.Builder restClientBuilder) {
        this.oauthProperties = oauthProperties;
        this.userService = userService;
        this.restClient = restClientBuilder.build();
    }

    /**
     * 用授权码完成登录/注册：换令牌、取用户信息、查找或创建本地用户。
     *
     * @param provider   google / github
     * @param code       授权码
     * @param redirectUri 回调地址，必须与 OAuth 应用后台一致
     * @return 登录后的本地用户
     */
    public User login(String provider, String code, String redirectUri) {
        OAuthProperties.Provider config = getConfig(provider);
        if (!config.isConfigured()) {
            throw new BusinessException(ErrorCode.OAUTH_NOT_CONFIGURED);
        }

        String accessToken = exchangeCode(provider, config, code, redirectUri);
        OAuthUserInfo info = fetchUserInfo(provider, accessToken);

        return userService.findOrCreateOAuthUser(
                provider,
                info.id,
                info.email,
                info.name,
                info.avatar);
    }

    public boolean isConfigured(String provider) {
        return getConfig(provider).isConfigured();
    }

    private OAuthProperties.Provider getConfig(String provider) {
        return switch (provider) {
            case "google" -> oauthProperties.getGoogle();
            case "github" -> oauthProperties.getGithub();
            default -> throw new BusinessException(ErrorCode.OAUTH_PROVIDER_UNSUPPORTED);
        };
    }

    private String exchangeCode(String provider, OAuthProperties.Provider config, String code, String redirectUri) {
        return switch (provider) {
            case "google" -> exchangeGoogleCode(config, code, redirectUri);
            case "github" -> exchangeGitHubCode(config, code, redirectUri);
            default -> throw new BusinessException(ErrorCode.OAUTH_PROVIDER_UNSUPPORTED);
        };
    }

    @SuppressWarnings("unchecked")
    private String exchangeGoogleCode(OAuthProperties.Provider config, String code, String redirectUri) {
        Map<String, String> body = Map.of(
                "client_id", config.getClientId(),
                "client_secret", config.getClientSecret(),
                "code", code,
                "grant_type", "authorization_code",
                "redirect_uri", redirectUri);

        try {
            Map<String, Object> response = restClient.post()
                    .uri("https://oauth2.googleapis.com/token")
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_FORM_URLENCODED_VALUE)
                    .body(formBody(body))
                    .retrieve()
                    .body(Map.class);
            if (response == null || response.get("access_token") == null) {
                String error = response != null ? String.valueOf(response.get("error")) : "null";
                String errorDescription = response != null
                        ? String.valueOf(response.get("error_description")) : "null";
                log.warn("Google token exchange failed, response error={}, description={}",
                        error, errorDescription);
                throw new BusinessException(ErrorCode.OAUTH_AUTHORIZE_FAILED,
                        "Google 令牌交换失败: " + error + " - " + errorDescription);
            }
            return (String) response.get("access_token");
        } catch (BusinessException e) {
            // 上面已带上 Google 返回的 error/error_description，原样抛出，
            // 否则会被下面的兜底 catch 吞成没有细节的「Google 授权失败」。
            throw e;
        } catch (Exception e) {
            log.warn("google token exchange failed", e);
            throw new BusinessException(ErrorCode.OAUTH_AUTHORIZE_FAILED, "Google 授权失败");
        }
    }

    @SuppressWarnings("unchecked")
    private String exchangeGitHubCode(OAuthProperties.Provider config, String code, String redirectUri) {
        Map<String, String> body = Map.of(
                "client_id", config.getClientId(),
                "client_secret", config.getClientSecret(),
                "code", code,
                "redirect_uri", redirectUri);

        try {
            Map<String, Object> response = restClient.post()
                    .uri("https://github.com/login/oauth/access_token")
                    .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                    .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_FORM_URLENCODED_VALUE)
                    .body(formBody(body))
                    .retrieve()
                    .body(Map.class);
            if (response == null || response.get("access_token") == null) {
                String error = response != null ? String.valueOf(response.get("error")) : "null";
                String errorDescription = response != null ? String.valueOf(response.get("error_description")) : "null";
                log.warn("GitHub token exchange failed, response error={}, description={}", error, errorDescription);
                throw new BusinessException(ErrorCode.OAUTH_AUTHORIZE_FAILED, "GitHub 令牌交换失败: " + error + " - " + errorDescription);
            }
            return (String) response.get("access_token");
        } catch (BusinessException e) {
            // 上面已带上 GitHub 返回的 error/error_description，原样抛出，
            // 否则会被下面的兜底 catch 吞成没有细节的「GitHub 授权失败」。
            throw e;
        } catch (Exception e) {
            log.warn("github token exchange failed", e);
            throw new BusinessException(ErrorCode.OAUTH_AUTHORIZE_FAILED, "GitHub 授权失败");
        }
    }

    private OAuthUserInfo fetchUserInfo(String provider, String accessToken) {
        return switch (provider) {
            case "google" -> fetchGoogleUserInfo(accessToken);
            case "github" -> fetchGitHubUserInfo(accessToken);
            default -> throw new BusinessException(ErrorCode.OAUTH_PROVIDER_UNSUPPORTED);
        };
    }

    @SuppressWarnings("unchecked")
    private OAuthUserInfo fetchGoogleUserInfo(String accessToken) {
        Map<String, Object> info = restClient.get()
                .uri("https://www.googleapis.com/oauth2/v3/userinfo")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .retrieve()
                .body(Map.class);
        if (info == null) {
            throw new BusinessException(ErrorCode.OAUTH_AUTHORIZE_FAILED, "获取 Google 用户信息失败");
        }
        String subject = blankToNull(Objects.toString(info.get("sub"), null));
        if (subject == null) {
            throw new BusinessException(ErrorCode.OAUTH_AUTHORIZE_FAILED,
                    "Google 未返回用户标识，请检查 scope 是否包含 openid");
        }
        String email = blankToNull(Objects.toString(info.get("email"), null));
        if (!Boolean.TRUE.equals(info.get("email_verified"))) {
            email = null;
        }
        return new OAuthUserInfo(
                subject,
                email,
                blankToNull(Objects.toString(info.get("name"), null)),
                blankToNull(Objects.toString(info.get("picture"), null)));
    }

    @SuppressWarnings("unchecked")
    private OAuthUserInfo fetchGitHubUserInfo(String accessToken) {
        Map<String, Object> user = restClient.get()
                .uri("https://api.github.com/user")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                .header(HttpHeaders.USER_AGENT, "minicoze-server")
                .retrieve()
                .body(Map.class);
        if (user == null) {
            throw new BusinessException(ErrorCode.OAUTH_AUTHORIZE_FAILED, "获取 GitHub 用户信息失败");
        }

        String email = blankToNull((String) user.get("email"));
        if (email == null) {
            try {
                List<Map<String, Object>> emails = restClient.get()
                        .uri("https://api.github.com/user/emails")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                        .header(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                        .header(HttpHeaders.USER_AGENT, "minicoze-server")
                        .retrieve()
                        .body(List.class);
                if (emails != null) {
                    for (Map<String, Object> entry : emails) {
                        // 🔴 只认 verified=true 的邮箱：GitHub 允许在资料里填任意未验证邮箱，
                        //    采信它就等于任何人可以声称自己是别人（审查报告 P1 2.2 账号接管）
                        if (!Boolean.TRUE.equals(entry.get("verified"))) {
                            continue;
                        }
                        String candidate = blankToNull(Objects.toString(entry.get("email"), null));
                        if (candidate != null && (email == null || Boolean.TRUE.equals(entry.get("primary")))) {
                            email = candidate;
                        }
                    }
                }
            } catch (Exception e) {
                log.warn("fetch github emails failed", e);
            }
        }

        String githubId = blankToNull(Objects.toString(user.get("id"), null));
        if (githubId == null) {
            throw new BusinessException(ErrorCode.OAUTH_AUTHORIZE_FAILED, "GitHub 未返回用户标识");
        }
        return new OAuthUserInfo(
                githubId,
                email,
                blankToNull((String) user.get("name")),
                blankToNull((String) user.get("avatar_url")));
    }

    /** 第三方可选字段缺失时统一按 null 处理，空串与空白串同样归为缺失，避免落库成 "null" / "" */
    private static String blankToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private String formBody(Map<String, String> params) {
        StringBuilder sb = new StringBuilder();
        params.forEach((k, v) -> {
            if (!sb.isEmpty()) {
                sb.append("&");
            }
            sb.append(k).append("=").append(java.net.URLEncoder.encode(v, java.nio.charset.StandardCharsets.UTF_8));
        });
        return sb.toString();
    }

    private record OAuthUserInfo(String id, String email, String name, String avatar) {
    }
}
