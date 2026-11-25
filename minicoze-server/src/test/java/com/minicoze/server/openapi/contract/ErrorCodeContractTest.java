package com.minicoze.server.openapi.contract;

import com.minicoze.server.common.ApiPathDomains;
import com.minicoze.server.common.ErrorCode;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 错误码契约：{@link ErrorCode} 与对外 OpenAPI 规范之间不许漂移。
 *
 * <p>这个类解决的问题是「改了一处忘另一处」：错误码定义在 Java 枚举里，
 * 文档是手写的 JSON，两边没有编译期约束。加一个码、改一个 HTTP 状态、
 * 或者文档里打错一个数字，都不会有人报错，直到调用方按文档写出错误的判断。
 *
 * <p>规范文件不存在时跳过（用 {@link Assumptions}），不把测试红掉 ——
 * 文件在仓库根的 {@code docs/} 下，有些环境只跑模块目录，找不到属正常。
 */
class ErrorCodeContractTest {

    /** 相对 minicoze-server 模块目录 */
    private static final Path SPEC = Path.of("..", "docs", "核心D-OpenAPI.json");

    /**
     * 对外开放面（/v1/agents/**、/v1/usage）必须写进文档的错误码。
     *
     * <p>这是硬清单而不是从枚举里自动推导：枚举里有大量管理面/知识库/模型的码，
     * 它们不该出现在对外文档里。这里只锁定「对外调用方需要知道的那些」。
     */
    private static final Map<Integer, Integer> PUBLIC_CODES = Map.of(
            40000, 400,
            40100, 401,
            40101, 401,
            40400, 404,
            42900, 429,
            50000, 500,
            50201, 502,
            50401, 504);

    /** 文档里出现的 5 位业务码（4xxxx / 5xxxx） */
    private static final Pattern CODE_PATTERN = Pattern.compile("\\b([45]\\d{4})\\b");

    private static String spec() throws IOException {
        Assumptions.assumeTrue(Files.exists(SPEC),
                "未找到 OpenAPI 规范，跳过契约校验：" + SPEC.toAbsolutePath());
        return Files.readString(SPEC, StandardCharsets.UTF_8);
    }

    @Test
    void everyCodeInSpecExistsInEnum() throws IOException {
        Set<Integer> documented = extractCodes(spec());

        Set<Integer> unknown = new LinkedHashSet<>();
        for (Integer code : documented) {
            if (ErrorCode.fromCode(code) == null) {
                unknown.add(code);
            }
        }

        assertTrue(unknown.isEmpty(),
                "OpenAPI 里出现��� ErrorCode 枚举中不存在的错误码：" + unknown
                        + "（文档写错，或代码里删了码却没改文档）");
    }

    @Test
    void everyPublicCodeIsDocumented() throws IOException {
        Set<Integer> documented = extractCodes(spec());

        Set<Integer> missing = new LinkedHashSet<>();
        for (Integer code : PUBLIC_CODES.keySet()) {
            if (!documented.contains(code)) {
                missing.add(code);
            }
        }

        assertTrue(missing.isEmpty(),
                "对外错误码没有写进 OpenAPI 规范：" + missing
                        + "（新增了对外错误码，但文档没同步）");
    }

    /**
     * 参数错误码在枚举里是「管理面默认 200」，对外域由
     * {@code GlobalExceptionHandler.paramErrorStatus()} 按域改判成 400。
     *
     * <p>所以这里不能直接拿 {@code ErrorCode.getHttpStatus()} 去比对外域的 400 ——
     * 那条断言会永远失败。真正要锁的是「双域边界没被改坏」：
     * 对外域路径清单仍然是 /v1/agents/** 与 /v1/usage。
     */
    @Test
    void apiKeyDomainCoversOnlyPublicPaths() {
        Set<String> patterns = Set.of(ApiPathDomains.API_KEY_ANT_PATTERNS);

        assertEquals(Set.of("/v1/agents/**", "/v1/usage"), patterns,
                "对外开放面的路径清单变了，OpenAPI 里的双域口径描述要跟着改");

        // 边界写法必须精确：/v1/agents 与 /v1/agents/1 都算域内，/v1/agentsabc 不算
        assertTrue(ApiPathDomains.isApiKeyDomain("/v1/agents"),
                "/v1/agents 本身属于 API Key 域");
        assertTrue(ApiPathDomains.isApiKeyDomain("/v1/agents/2117296136080928770/run"),
                "带 agentId 的旧地址属于 API Key 域");
        assertTrue(ApiPathDomains.isApiKeyDomain("/v1/agents/run"),
                "不带 agentId 的新地址属于 API Key 域");
        assertFalse(ApiPathDomains.isApiKeyDomain("/v1/agentsabc"),
                "/v1/agentsabc 不属于 API Key 域，别被前缀匹配漏进来");
        assertFalse(ApiPathDomains.isApiKeyDomain("/v1/api-keys"),
                "API Key 管理接口走 JWT 域");
    }

    private static Set<Integer> extractCodes(String text) {
        Set<Integer> codes = new LinkedHashSet<>();
        Matcher matcher = CODE_PATTERN.matcher(text);
        while (matcher.find()) {
            codes.add(Integer.parseInt(matcher.group(1)));
        }
        return codes;
    }
}

