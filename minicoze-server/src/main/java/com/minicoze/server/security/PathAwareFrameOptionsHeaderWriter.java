package com.minicoze.server.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.web.header.HeaderWriter;

/**
 * 按路径写 {@code X-Frame-Options}。
 *
 * <p>🔑 <b>为什么需要</b>：Spring Security 默认给所有响应加
 * {@code X-Frame-Options: DENY}（防点击劫持）。但文件预览弹窗正是用 iframe
 * 内嵌浏览器内置 PDF 阅读器，DENY 会让浏览器拒绝渲染 ——
 * 实测表现为「点开 PDF 就变成下载」，iframe 里一片空白。
 *
 * <p>🔒 <b>为什么只放开这一条路径</b>：全局改 SAMEORIGIN 会削弱其它页面的
 * 点击劫持防护。这里只对 {@code /upload/files/{id}/raw} 放开，且用 SAMEORIGIN
 * 而不是 ALLOW-FROM —— SAMEORIGIN 只允许同源嵌套，跨站页面仍然嵌不进来，
 * 防护强度不变。
 *
 * <p>安全前提：该端点只回显「已存在于文件表里」的文件字节，且 Content-Type
 * 经过白名单过滤（SVG 不内嵌，见 {@code FileRawServiceImpl}），
 * 不会成为 XSS 载体。
 *
 * <p>用 {@code response.setHeader}（替换语义）而不是 {@code addHeader}（追加语义），
 * 所以无论这个 writer 在默认 writer 之前还是之后执行，最终值都只留一个。
 */
public class PathAwareFrameOptionsHeaderWriter implements HeaderWriter {

    /** 需要放行的路径形态：{@code /upload/files/{id}/raw}（不含 context-path） */
    private static final String RAW_SEGMENT = "/raw";

    @Override
    public void writeHeaders(HttpServletRequest request, HttpServletResponse response) {
        boolean allowSameOrigin = isRawPath(request);
        response.setHeader("X-Frame-Options", allowSameOrigin ? "SAMEORIGIN" : "DENY");
    }

    /** 请求路径是否命中 {@code /upload/files/{id}/raw} */
    static boolean isRawPath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if (uri == null) {
            return false;
        }
        // requestURI 含 context-path（/api），这里只关心最后两段
        int lastSlash = uri.lastIndexOf('/');
        if (lastSlash < 0 || !RAW_SEGMENT.equals(uri.substring(lastSlash))) {
            return false;
        }
        int prevSlash = uri.lastIndexOf('/', lastSlash - 1);
        if (prevSlash < 0) {
            return false;
        }
        String parent = uri.substring(prevSlash + 1, lastSlash);
        // 上一段必须是文件 id（纯数字）
        if (parent.isEmpty()) {
            return false;
        }
        for (int i = 0; i < parent.length(); i++) {
            if (!Character.isDigit(parent.charAt(i))) {
                return false;
            }
        }
        // 再上一段必须是 files
        int filesSlash = uri.lastIndexOf('/', prevSlash - 1);
        if (filesSlash < 0) {
            return false;
        }
        return "files".equals(uri.substring(filesSlash + 1, prevSlash));
    }
}
