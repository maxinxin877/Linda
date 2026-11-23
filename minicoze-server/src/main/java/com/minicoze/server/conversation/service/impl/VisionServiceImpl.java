package com.minicoze.server.conversation.service.impl;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.fasterxml.jackson.databind.JsonNode;
import com.minicoze.server.common.http.ChatEndpoints;
import com.minicoze.server.conversation.service.VisionContext;
import com.minicoze.server.conversation.service.VisionService;

import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * 视觉理解：把一张图片转成文字描述。
 *
 * 为什么改名为 VisionServiceImpl（原 GlmVisionServiceImpl）：凭据改为按 Agent
 * 从 model_config 取之后，本类可以服务任何 OpenAI 兼容或 Anthropic 协议的
 * 视觉模型，不再只服务智谱。类名带厂商会误导后来人以为它写死了。
 *
 * 选型背景（2026-11-15 实测）：免费的 GLM-4.6V-Flash 在高峰期持续返回
 * 1305「访问量过大」，连续 4 次全部失败。生产环境不能依赖免费档。
 *
 * 失败一律返回 null，绝不抛异常：
 * 视觉理解是增强能力，它挂了应该是「模型看不到图」，而不是「整轮对话失败」。
 * 与 ContextCompressionService 同一口径。
 */
@Service
public class VisionServiceImpl implements VisionService {

    private static final Logger log = LoggerFactory.getLogger(VisionServiceImpl.class);

    /** 图片字节上限。base64 后体积膨胀约 33%，太大既慢又容易被上游拒绝 */
    private static final int MAX_IMAGE_BYTES = 5 * 1024 * 1024;

    /** 视觉描述的 token 上限。Anthropic 下 max_tokens 必填，实测 800 足够转写整屏报错信息 */
    private static final int VISION_MAX_TOKENS = 800;

    /** 描述提示词。要求客观描述，不预设用户意图 —— 具体问题由主模型接着问 */
    private static final String DESCRIBE_PROMPT =
            "请客观、完整地描述这张图片的内容。若图片包含文字（截图、表格、报错信息等），"
                    + "请原样准确转写出来。只输出描述本身，不要任何前缀或解释。";

    private final long timeoutMs;
    private final RestClient restClient;

    /**
     * 生产用主构造器。
     *
     * 凭据（baseUrl / apiKey / model / protocol）不再从这里注入：它们按 Agent
     * 从 model_config 取，由调用方通过 {@link VisionContext} 传进来。
     * 这个类因此是无状态的，可以安全地被所有 Agent 共用。
     *
     * 必须显式标 {@code @Autowired}：类里还有一个供测试注入 RestClient 的次级构造器，
     * 两个构造器共存时 Spring 无法自行判断用哪个，会退回寻找无参构造器并报
     * "No default constructor found"，整个上下文起不来（实测踩过，
     * 1053 个测试里 60 个报这个错）。
     */
    @Autowired
    public VisionServiceImpl(@Value("${minicoze.vision.timeout-ms:15000}") long timeoutMs) {
        this.timeoutMs = timeoutMs;

        /*
          用 JdkClientHttpRequestFactory 显式设超时。
          默认的 RestClient 没有读超时，视觉模型卡住时会把对话线程一直挂在那里 ——
          表现为「用户发完消息页面一直转圈」，比报错更难排查。
        */
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory();
        factory.setReadTimeout(Duration.ofMillis(timeoutMs));
        this.restClient = RestClient.builder().requestFactory(factory).build();

        log.info("[vision] 已初始化 timeout={}ms（凭据按 Agent 从 model_config 取）", timeoutMs);
    }

    /**
     * 供单元测试注入 RestClient 的构造器（包可见）。
     *
     * 为什么不改成构造器注入 RestClient：生产装配需要按配置建带超时的客户端，
     * 做成 @Bean 会让「超时随配置变」这件事散到配置类里，反而不直观。
     * 用一个只给测试用的次级构造器，生产路径与原来完全一致。
     */
    VisionServiceImpl(RestClient restClient) {
        this.timeoutMs = 15000L;
        this.restClient = restClient;
    }

    @Override
    public boolean available(VisionContext ctx) {
        return ctx != null
                && ctx.baseUrl() != null && !ctx.baseUrl().isBlank()
                && ctx.apiKey() != null && !ctx.apiKey().isBlank()
                && ctx.model() != null && !ctx.model().isBlank();
    }

    @Override
    public String describe(VisionContext ctx, byte[] imageBytes, String mimeType, String traceId) {
        return describe(ctx, imageBytes, mimeType, traceId, null);
    }

    @Override
    public String describe(VisionContext ctx, byte[] imageBytes, String mimeType,
                           String traceId, String question) {
        if (!available(ctx)) {
            // 没绑视觉模型 / 模型被停用：不是错误，是该 Agent 不支持读图
            return null;
        }
        if (imageBytes == null || imageBytes.length == 0) {
            return null;
        }
        if (imageBytes.length > MAX_IMAGE_BYTES) {
            // 不抛：记录后返回 null，让调用方把「图片过大」写进用户可见的说明
            log.warn("[vision] 图片超过 {} 字节上限，跳过理解 traceId={} size={}",
                    MAX_IMAGE_BYTES, traceId, imageBytes.length);
            return null;
        }

        String protocol = ctx.protocol();
        String baseUrl = ctx.baseUrl().replaceAll("/+$", "");
        String encoded = Base64.getEncoder().encodeToString(imageBytes);

        long started = System.currentTimeMillis();
        try {
            // OpenAI 分支要一个 data URI；Anthropic 分支用 base64 + media_type 两个字段
            String dataUrl = "data:" + normalizeMime(mimeType) + ";base64," + encoded;

            String uri = ChatEndpoints.chatUri(baseUrl, protocol);
            RestClient.RequestBodySpec spec = restClient.post()
                    .uri(URI.create(uri))
                    .header(ChatEndpoints.apiKeyHeaderName(protocol),
                            ChatEndpoints.apiKeyHeaderValue(ctx.apiKey(), protocol))
                    .contentType(MediaType.APPLICATION_JSON);
            if (ChatEndpoints.isAnthropic(protocol)) {
                // anthropic-version 是必填头，缺了上游拒绝。起初漏了这一步，
                // 是协议分支测试抓出来的 —— 只看「有没有返回描述」发现不了。
                spec = spec.header("anthropic-version", ChatEndpoints.ANTHROPIC_VERSION);
            }
            JsonNode root = spec
                    .body(buildBody(ctx.model(), protocol, dataUrl, encoded, mimeType, question))
                    .retrieve()
                    .body(JsonNode.class);

            String text = extractText(root, protocol);
            if (text == null || text.isBlank()) {
                log.warn("[vision] 上游返回空描述 traceId={}", traceId);
                return null;
            }
            log.info("[vision] 图片理解完成 traceId={} 耗时={}ms 描述长度={}",
                    traceId, System.currentTimeMillis() - started, text.length());
            return text;
        } catch (Exception ex) {
            /*
              捕获所有异常而不是分类处理：
              视觉理解失败不影响主流程，分太细没有收益，反而容易漏掉某类异常
              导致整轮对话被拖垮。日志里给足信息用于排查即可。
            */
            log.warn("[vision] 图片理解失败 traceId={} 耗时={}ms reason={}",
                    traceId, System.currentTimeMillis() - started, ex.getMessage());
            return null;
        }
    }

    /**
     * 组装请求体。
     *
     * 两套协议的图片块结构完全不同，这是视觉场景与文本场景最大的差异：
     * - OpenAI：{type:image_url, image_url:{url:"data:image/png;base64,..."}}
     * - Anthropic：{type:image, source:{type:base64, media_type, data}}
     *   Anthropic 的 media_type 与 data 是分开的两个字段，不能塞成一个 data URI。
     */
    /**
     * 按有没有具体问题选择提示词。
     *
     * 有问题时必须**收紧**描述范围并允许只回答一部分 —— 否则视觉模型会
     * 把整张图连同无关内容全转述一遍，用户问的那一点反而被淹没。
     * 同时要求它明确说「图里没有」，避免为了完成任务而编造。
     */
    private String promptFor(String question) {
        if (question == null || question.isBlank()) {
            return DESCRIBE_PROMPT;
        }
        return "用户针对这张图片提问：" + question.trim() + "\n"
                + "请只依据图片中可见的内容回答。若图片里没有相关信息，"
                + "直接回答「图片中没有找到相关信息」，不要猜测或编造。"
                + "涉及文字、数字、表格时请原样引用。只输出答案本身，不要前缀说明。";
    }

    private Map<String, Object> buildBody(String model, String protocol,
                                          String dataUrl, String base64Data, String mimeType,
                                          String question) {
        Map<String, Object> imagePart;
        if (ChatEndpoints.isAnthropic(protocol)) {
            Map<String, Object> source = new LinkedHashMap<>();
            source.put("type", "base64");
            // media_type 必须是规范 MIME（image/jpeg 而非 image/jpg），由 normalizeMime 保证
            source.put("media_type", normalizeMime(mimeType));
            source.put("data", base64Data);

            imagePart = new LinkedHashMap<>();
            imagePart.put("type", "image");
            imagePart.put("source", source);
        } else {
            Map<String, Object> imageUrl = new LinkedHashMap<>();
            imageUrl.put("url", dataUrl);

            imagePart = new LinkedHashMap<>();
            imagePart.put("type", "image_url");
            imagePart.put("image_url", imageUrl);
        }

        Map<String, Object> textPart = new LinkedHashMap<>();
        textPart.put("type", "text");
        textPart.put("text", promptFor(question));

        // 图片在前、提示在后：与智谱文档示例一致，实测识别正常；
        // Anthropic 也接受这个顺序
        List<Map<String, Object>> content = new ArrayList<>();
        content.add(imagePart);
        content.add(textPart);

        Map<String, Object> message = new LinkedHashMap<>();
        message.put("role", "user");
        message.put("content", content);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", List.of(message));
        if (ChatEndpoints.isAnthropic(protocol)) {
            // Anthropic 的 max_tokens 必填，且探测时显式关思维链：
            // 视觉描述是客观转写，思维链只增加成本与延迟
            body.put("max_tokens", VISION_MAX_TOKENS);
            body.put("thinking", Map.of("type", "disabled"));
        }
        return body;
    }

    /**
     * 取响应正文；结构不符返回 null 交由调用方降级。
     *
     * - OpenAI：choices[0].message.content 是字符串
     * - Anthropic：content 是块数组，要挑 type=="text" 的块。
     *   直接取 content[0] 会拿到 thinking 块（若上游默认开思维链），
     *   表现为「描述里全是模型的内心独白」。
     */
    private String extractText(JsonNode root, String protocol) {
        if (root == null) {
            return null;
        }
        if (ChatEndpoints.isAnthropic(protocol)) {
            JsonNode blocks = root.path("content");
            if (!blocks.isArray() || blocks.isEmpty()) {
                return null;
            }
            StringBuilder text = new StringBuilder();
            for (JsonNode block : blocks) {
                if ("text".equals(block.path("type").asText())) {
                    JsonNode value = block.path("text");
                    if (value.isTextual()) {
                        text.append(value.asText());
                    }
                }
            }
            return text.length() == 0 ? null : text.toString();
        }
        JsonNode choices = root.path("choices");
        if (!choices.isArray() || choices.isEmpty()) {
            return null;
        }
        JsonNode content = choices.get(0).path("message").path("content");
        return content.isTextual() ? content.asText() : null;
    }

    /** 上游只认标准 MIME；拿不到就按 png 兜底，比传空串安全 */
    private String normalizeMime(String mimeType) {
        if (mimeType == null || mimeType.isBlank()) {
            return "image/png";
        }
        String lower = mimeType.toLowerCase();
        return lower.startsWith("image/") ? lower : "image/png";
    }
}
