package com.minicoze.server.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * OAuth 2.0 配置（前缀 minicoze.oauth）。
 */
@ConfigurationProperties(prefix = "minicoze.oauth")
public class OAuthProperties {

    private Provider google = new Provider();
    private Provider github = new Provider();
    private String redirectUri = "http://localhost:3000/oauth/callback";

    public Provider getGoogle() {
        return google;
    }

    public void setGoogle(Provider google) {
        this.google = google;
    }

    public Provider getGithub() {
        return github;
    }

    public void setGithub(Provider github) {
        this.github = github;
    }

    public String getRedirectUri() {
        return redirectUri;
    }

    public void setRedirectUri(String redirectUri) {
        this.redirectUri = redirectUri;
    }

    /**
     * 单个 OAuth 提供商配置。
     */
    public static class Provider {
        private String clientId;
        private String clientSecret;

        public String getClientId() {
            return clientId;
        }

        public void setClientId(String clientId) {
            this.clientId = clientId;
        }

        public String getClientSecret() {
            return clientSecret;
        }

        public void setClientSecret(String clientSecret) {
            this.clientSecret = clientSecret;
        }

        public boolean isConfigured() {
            return clientId != null && !clientId.isBlank()
                    && clientSecret != null && !clientSecret.isBlank();
        }
    }
}
