package com.minicoze.server.security;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** JWT Cookie 读写工具。 */
public final class CookieUtil {

    public static final String ACCESS_TOKEN_COOKIE = "access_token";
    public static final String REFRESH_TOKEN_COOKIE = "refresh_token";

    private CookieUtil() {
    }

    /**
     * 下发 httpOnly Cookie。
     *
     * @param maxAge 有效期（秒），0 表示清除
     */
    public static void addCookie(HttpServletResponse response, String name, String value,
                                 int maxAge, boolean secure) {
        // SameSite 无法通过 Cookie 对象设置，故手拼 Set-Cookie 头。
        // 不要同时调 response.addCookie()，否则同一 Cookie 会下发两次。
        StringBuilder header = new StringBuilder()
                .append(name).append('=').append(value)
                .append("; Path=/")
                .append("; Max-Age=").append(maxAge)
                .append("; HttpOnly")
                .append("; SameSite=Lax");
        if (secure) {
            header.append("; Secure");
        }
        response.addHeader("Set-Cookie", header.toString());
    }

    public static void clearCookie(HttpServletResponse response, String name, boolean secure) {
        addCookie(response, name, "", 0, secure);
    }

    public static String getCookieValue(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }
}
