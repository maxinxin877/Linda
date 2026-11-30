package com.minicoze.server.plugin.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.core.type.TypeReference;
import com.minicoze.server.agent.entity.AgentEntity;
import com.minicoze.server.agent.mapper.AgentMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.support.JsonTruncator;
import com.minicoze.server.modelmanagement.service.ApiKeyCryptoService;
import com.minicoze.server.plugin.dto.CreatePluginRequestDTO;
import com.minicoze.server.plugin.dto.CreatePluginToolRequestDTO;
import com.minicoze.server.plugin.dto.TestToolRequestDTO;
import com.minicoze.server.plugin.dto.UpdatePluginRequestDTO;
import com.minicoze.server.plugin.dto.UpdatePluginToolRequestDTO;
import com.minicoze.server.plugin.entity.PluginEntity;
import com.minicoze.server.plugin.entity.PluginInvocationEntity;
import com.minicoze.server.plugin.entity.PluginToolEntity;
import com.minicoze.server.plugin.mapper.PluginInvocationMapper;
import com.minicoze.server.plugin.mapper.PluginMapper;
import com.minicoze.server.plugin.mapper.PluginToolMapper;
import com.minicoze.server.plugin.service.PluginService;
import com.minicoze.server.plugin.support.PluginArgsValidator;
import com.minicoze.server.plugin.support.PluginInvokeRetrier;
import com.minicoze.server.plugin.support.PluginRateLimiter;
import com.minicoze.server.plugin.vo.PluginDetailVO;
import com.minicoze.server.plugin.vo.PluginToolVO;
import com.minicoze.server.plugin.vo.PluginVO;
import com.minicoze.server.plugin.vo.ToolInvokeVO;
import com.minicoze.server.security.CurrentUserHolder;
import com.minicoze.server.security.TraceIdContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.web.client.RestTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * Service implementation for plugin management and operations.
 * Handles CRUD operations for plugins and tools, as well as tool invocation.
 */
@Service
public class PluginServiceImpl implements PluginService {

    private static final Logger log = LoggerFactory.getLogger(PluginServiceImpl.class);

    private final PluginMapper pluginMapper;
    private final PluginToolMapper toolMapper;
    private final PluginInvocationMapper invocationMapper;
    private final AgentMapper agentMapper;
    private final ObjectMapper objectMapper;

    /** 插件级限流：按 pluginId 计窗口内调用次数，超限抛 42900 */
    private final PluginRateLimiter pluginRateLimiter;
    /** 非 final：单测需要注入可控的 RestTemplate 来模拟 Python 侧的各种返回。 */
    private RestTemplate restTemplate;

    // 🔴 读取配置中的 AI 服务地址，防止在 Docker 环境下 localhost 失效
    @Value("${minicoze.ai.base-url}")
    private String aiBaseUrl;

    /**
     * 调 Python 内部接口用的服务令牌。
     *
     * 走 Spring 配置（{@code minicoze.internal.token} ← {@code AGENT_INTERNAL_TOKEN}），
     * 不再直接 {@code System.getenv}：
     * - 环境变量只在进程启动那一刻读得到，单测/IDE 里由 Spring 注入才能替换；
     * - 值缺失时启动期已有 fail-fast（{@code InternalTokenProperties}），
     *   业务代码只做兜底，避免把字面量 "null" 当令牌发出去。
     */
    @Value("${minicoze.internal.token:}")
    private String internalToken;

    /**
     * 插件调用总尝试次数（含首次），默认 2 表示失败后重试一次。
     *
     * 为什么默认只重试一次：工具侧耗时以秒计（天气 ~15s），多试几次会把
     * 一次对话的总时长拖到分钟级；一次重试已能覆盖绝大多数瞬时抖动。
     */
    @Value("${minicoze.plugin.max-attempts:2}")
    private int pluginMaxAttempts;

    /** 重试退避基数（毫秒），第 n 次重试等待 n 倍，避免立刻重试又撞上同一个故障 */
    @Value("${minicoze.plugin.retry-backoff-ms:300}")
    private long pluginRetryBackoffMs;

    /**
     * 内置工具白名单，比对的是 {@code plugin_tool.code}（裸 tool.code）。
     *
     * 命名约定（docs/46 终版，2026-11-18 落地）：
     * plugin.code 与 tool.code **都不含双下划线**，完整工具名由核心 E 拼成
     * {@code plugin.code + "__" + tool.code}，因此工具名里 plugin.code 只出现一次。
     *
     * 这里必须写裸 tool.code。曾经写的是 {@code weather__get_weather} 这种
     *    「看着像完整名」的形态（因为当时 tool.code 恰好长这样），于是完整名被拼成
     *    {@code weather__weather__get_weather} —— 模型面对重复前缀会返回空的
     *    function.name，Python 侧报「未注册的工具」（2026-11-18 实测 24 次全失败）。
     *
     * 见 PluginInvocationWriteOrderTest#builtInWhitelistMatchesRealToolCodes。
     */
    private static final List<String> BUILT_IN_TOOLS = Arrays.asList(
            "get_current_time",
            "echo_text",
            "get_weather",
            "web_search",
            "request",
            "calculator"
    );

    /**
     * 内置插件占用的命名空间（plugin.code 前缀）。
     *
     * 🔴 为什么要拦：插件 code 会成为工具名的前缀（{@code code__tool}），
     * 而工作流/Agent 侧解析工具是**按全局 toolCode 查**的。任何登录用户都能
     * POST /plugins 造一个 code 为 {@code system_xx} 的插件，再挂上同名工具，
     * 就能冒充内置工具抢占解析结果 —— 这属于越权写入平台命名空间。
     * 一期内置目录由迁移脚本维护，用户侧只允许使用自有前缀。
     */
    private static final List<String> RESERVED_PLUGIN_CODE_PREFIXES = Arrays.asList(
            "system", "weather", "search", "http", "math"
    );

    /** 工具类型：Python 侧已注册的内置实现 */
    private static final String TOOL_TYPE_BUILTIN = "builtin";

    /** 工具类型：用户自建，按 httpConfig 发起真实请求 */
    private static final String TOOL_TYPE_HTTP = "http";

    /** 自定义工具允许的 HTTP 方法。只放这五个：TRACE / CONNECT 没有业务价值且易被滥用 */
    private static final List<String> ALLOWED_HTTP_METHODS =
            Arrays.asList("GET", "POST", "PUT", "PATCH", "DELETE");

    /** 没有 body 的方法，参数一律走 query，不做 body 拼接 */
    private static final List<String> BODYLESS_HTTP_METHODS =
            Arrays.asList("GET", "DELETE");

    /**
     * 私网 / 回环 / 链路本地网段前缀。
     *
     * <p>为什么要在建工具时就拦：工具配置的 url 由服务端发出请求，用户只要填一个
     * {@code http://127.0.0.1:8080/api/...} 或云厂商的 {@code 169.254.169.254}
     * 就能让平台替他访问内网 —— 典型的 SSRF。校验放在创建期而不是调用期，
     * 是因为创建期能给出"这个地址不允许"的明确提示，调用期只会表现为"执行失败"。
     *
     * <p>只做字符串前缀匹配，不做 DNS 解析：域名解析到内网（DNS rebinding）
     * 这一层拦不住，属于已知残余风险，真正的兜底应在出网侧（安全组 / 出口代理）。
     */
    private static final List<String> PRIVATE_HOST_PREFIXES = Arrays.asList(
            "localhost", "127.", "0.0.0.0", "10.", "192.168.", "169.254.", "[::1]", "[fe80:", "[fd"
    );

    private final ApiKeyCryptoService apiKeyCryptoService;

    /**
     * 是否允许自定义工具请求私网地址，默认禁止。
     *
     * <p>本地联调时需要放开（工具就是要打本机的 mock 服务），
     * 通过 {@code minicoze.plugin.http.allow-private-network=true} 打开。
     * 生产环境保持默认值。
     */
    @Value("${minicoze.plugin.http.allow-private-network:false}")
    private boolean allowPrivateNetwork;

    public PluginServiceImpl(PluginMapper pluginMapper, PluginToolMapper toolMapper,
                             PluginInvocationMapper invocationMapper, AgentMapper agentMapper,
                             ObjectMapper objectMapper, PluginRateLimiter pluginRateLimiter,
                             ApiKeyCryptoService apiKeyCryptoService) {
        this.pluginMapper = pluginMapper;
        this.toolMapper = toolMapper;
        this.invocationMapper = invocationMapper;
        this.agentMapper = agentMapper;
        this.objectMapper = objectMapper;
        this.pluginRateLimiter = pluginRateLimiter;
        this.apiKeyCryptoService = apiKeyCryptoService;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(3000);
        // 读超时必须比 Python 侧最慢的工具更长，否则会「Java 先放弃、Python 还在跑」：
        // 天气工具是 15s（plugin_tools.py），原来这里只有 10s，慢一点的天气请求
        // 必然被本端掐断，流水落 failed 而工具其实成功了，事后对不上账。
        // 取 20s = Python 侧最长 15s + 5s 网络/序列化余量。
        factory.setReadTimeout(20000);
        this.restTemplate = new RestTemplate(factory);
    }

    // ==================== 插件管理 ====================

    @Override
    public PluginDetailVO createPlugin(CreatePluginRequestDTO request) {
        // 归属校验①：内置命名空间是平台保留资源，用户侧不得占用/冒充
        assertPluginCodeNotReserved(request.getCode());

        // 只跟未删除的行比：删掉一个插件后，同一个 code 必须能重建。
        // 加了 isNull(deletedAt) 也才和 V2.10.1 之后的部分唯一索引口径一致，
        // 否则应用层先拦下来，用户看到的还是「code 已存在」但列表里找不到那条记录。
        Long count = pluginMapper.selectCount(new LambdaQueryWrapper<PluginEntity>()
                .eq(PluginEntity::getCode, request.getCode())
                .isNull(PluginEntity::getDeletedAt));
        if (count > 0) throw new BusinessException(ErrorCode.DUPLICATE_SUBMIT, "插件 code 已存在");

        PluginEntity entity = new PluginEntity();
        entity.setName(request.getName());
        entity.setCode(request.getCode());
        entity.setDescription(request.getDescription());
        entity.setIcon(request.getIcon());
        // 'builtin' 只归 V1.5.x 种子脚本写，用户走这里建的一律是 'custom'。
        // 前端据此区分「内置插件 / 自定义插件」，并只在 custom 上给删除入口。
        entity.setType("custom");
        entity.setStatus("active");
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());
        pluginMapper.insert(entity);
        return toDetailVO(entity, List.of());
    }

    @Override
    public List<PluginVO> listPlugins(String keyword) {
        LambdaQueryWrapper<PluginEntity> wrapper = new LambdaQueryWrapper<PluginEntity>()
                .isNull(PluginEntity::getDeletedAt)
                // 归属校验②：禁用插件不进列表 —— 状态是平台侧的可见性开关，
                // 不过滤会让「已下线」的插件继续被任何用户看到并尝试调用
                .eq(PluginEntity::getStatus, "active")
                .orderByDesc(PluginEntity::getCreatedAt);
        if (keyword != null && !keyword.trim().isEmpty()) {
            wrapper.like(PluginEntity::getName, keyword.trim());
        }
        return pluginMapper.selectList(wrapper).stream().map(this::toVO).collect(Collectors.toList());
    }

    @Override
    public PluginDetailVO getPluginDetail(String pluginId) {
        PluginEntity entity = getPluginOrThrow(pluginId);
        List<PluginToolEntity> tools = toolMapper.selectList(new LambdaQueryWrapper<PluginToolEntity>()
                .eq(PluginToolEntity::getPluginId, entity.getId())
                .isNull(PluginToolEntity::getDeletedAt));
        return toDetailVO(entity, tools);
    }

    @Override
    public PluginDetailVO addTool(String pluginId, CreatePluginToolRequestDTO request) {
        PluginEntity plugin = getPluginOrThrow(pluginId);

        String type = normalizeToolType(request.getType());

        // 两类工具走两套互斥的校验：
        // - builtin 的 code 必须命中 Python 侧已注册的实现，否则用户建得出来、
        //   调用时才 404，报错指向"工具不存在"，排查方向会被带偏；
        // - http 的 code 反过来必须不撞内置名，否则工具名解析时会出现两个候选，
        //   getPluginIdByToolCode 直接抛歧义（能建成功、调用才炸）。
        // 这两条互相矛盾，只能分开放，不能合成一个 contains 判断。
        JsonNode storedHttpConfig = null;
        if (TOOL_TYPE_HTTP.equals(type)) {
            assertCodeNotShadowBuiltin(request.getCode());
            storedHttpConfig = encryptHttpConfig(validateHttpConfig(request.getHttpConfig()));
        } else if (!BUILT_IN_TOOLS.contains(request.getCode())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "内置工具的 code 只能是内置工具名之一；要接入自己的接口，"
                            + "请把工具类型选为「自定义 HTTP」并填写请求地址");
        }

        // 同 plugin 查重也只比未删除行，理由同上（软删后可复用 code）
        Long count = toolMapper.selectCount(new LambdaQueryWrapper<PluginToolEntity>()
                .eq(PluginToolEntity::getPluginId, plugin.getId())
                .eq(PluginToolEntity::getCode, request.getCode())
                .isNull(PluginToolEntity::getDeletedAt));
        if (count > 0) throw new BusinessException(ErrorCode.DUPLICATE_SUBMIT, "该插件下工具 code 已存在");

        PluginToolEntity tool = new PluginToolEntity();
        tool.setPluginId(plugin.getId());
        tool.setName(request.getName());
        tool.setCode(request.getCode());
        tool.setDescription(request.getDescription());
        tool.setParameters(request.getParameters());
        tool.setOutputSchema(request.getOutputSchema());
        tool.setType(type);
        tool.setHttpConfig(storedHttpConfig);
        tool.setStatus("active");
        tool.setCreatedAt(LocalDateTime.now());
        tool.setUpdatedAt(LocalDateTime.now());
        toolMapper.insert(tool);
        return getPluginDetail(pluginId);
    }

    @Override
    @Transactional
    public void deletePlugin(String pluginId) {
        PluginEntity plugin = requireNotDeleted(pluginId);

        // 内置插件由 V1.5.x 种子脚本维护、Python 侧有对应实现，
        // 放开删除等于任何一个登录账号都能砍掉一段平台功能
        if ("builtin".equals(plugin.getType())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "内置插件由平台维护，不可删除");
        }

        long boundAgents = pluginMapper.countAliveAgentBindings(plugin.getId());
        if (boundAgents > 0) {
            throw new BusinessException(ErrorCode.RESOURCE_IN_USE,
                    "该插件已被 " + boundAgents + " 个 Agent 使用，请先在 Agent 编辑页解绑");
        }

        LocalDateTime now = LocalDateTime.now();
        // 工具行必须跟着软删：invokeTool 与 getPluginIdByToolCode 是按全局 tool.code 反查的，
        // 只标 plugin 那一行的话，这些工具照样能被解析到、照样写流水，等于删了个寂寞。
        int deletedTools = toolMapper.update(null, new LambdaUpdateWrapper<PluginToolEntity>()
                .eq(PluginToolEntity::getPluginId, plugin.getId())
                .isNull(PluginToolEntity::getDeletedAt)
                .set(PluginToolEntity::getDeletedAt, now)
                .set(PluginToolEntity::getUpdatedAt, now));

        pluginMapper.update(null, new LambdaUpdateWrapper<PluginEntity>()
                .eq(PluginEntity::getId, plugin.getId())
                .isNull(PluginEntity::getDeletedAt)
                .set(PluginEntity::getDeletedAt, now)
                .set(PluginEntity::getUpdatedAt, now));

        log.info("插件已软删除: pluginId={}, code={}, type={}, 连带工具 {} 条",
                plugin.getId(), plugin.getCode(), plugin.getType(), deletedTools);
    }

    @Override
    public PluginDetailVO updatePlugin(String pluginId, UpdatePluginRequestDTO request) {
        PluginEntity plugin = requireNotDeleted(pluginId);

        // 内置插件的名称与描述由 V1.5.x 种子脚本维护。允许修改会出现
        // 「改了 → 下次重建库被种子刷回去 → 用户以为没保存」的循环，
        // 比直接拒绝更难排查。
        if (isBuiltinPlugin(plugin)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "内置插件由平台维护，不可修改");
        }

        LocalDateTime now = LocalDateTime.now();
        // 用 UpdateWrapper 而不是 updateById：entity 上的 description / icon 是默认
        // NOT_NULL 策略，传 null 会被跳过，用户就没法把描述清空。
        // 这里 PUT 是全覆盖语义，null 必须真的写进库。
        pluginMapper.update(null, new LambdaUpdateWrapper<PluginEntity>()
                .eq(PluginEntity::getId, plugin.getId())
                .set(PluginEntity::getName, request.getName().trim())
                .set(PluginEntity::getDescription, request.getDescription())
                .set(PluginEntity::getIcon, request.getIcon())
                .set(PluginEntity::getUpdatedAt, now));

        return getPluginDetail(pluginId);
    }

    @Override
    public PluginDetailVO updatePluginStatus(String pluginId, String status) {
        PluginEntity plugin = requireNotDeleted(pluginId);

        // 内置插件是平台能力的一部分，停用等于单方面砍掉一段功能
        if (isBuiltinPlugin(plugin) && "disabled".equals(status)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "内置插件由平台维护，不可停用");
        }

        LocalDateTime now = LocalDateTime.now();
        pluginMapper.update(null, new LambdaUpdateWrapper<PluginEntity>()
                .eq(PluginEntity::getId, plugin.getId())
                .set(PluginEntity::getStatus, status)
                .set(PluginEntity::getUpdatedAt, now));

        // 不能调 getPluginDetail：它内部的 getPluginOrThrow 把 disabled 当成「不存在」，
        // 停用成功却回 404，前端会以为操作失败。这里直接拿工具列表手工组装。
        plugin.setStatus(status);
        plugin.setUpdatedAt(now);
        List<PluginToolEntity> tools = toolMapper.selectList(new LambdaQueryWrapper<PluginToolEntity>()
                .eq(PluginToolEntity::getPluginId, plugin.getId())
                .isNull(PluginToolEntity::getDeletedAt));
        return toDetailVO(plugin, tools);
    }

    @Override
    public PluginDetailVO updateTool(String pluginId, String toolId, UpdatePluginToolRequestDTO request) {
        getPluginOrThrow(pluginId);
        PluginToolEntity tool = requireTool(pluginId, toolId);

        JsonNode storedHttpConfig = tool.getHttpConfig();
        if (TOOL_TYPE_HTTP.equals(tool.getType())) {
            // 编辑时也必须重跑一遍创建期校验：url 被改成内网地址、method 被写成
            // 不支持的值，都是编辑入口才有的新风险，不能只在 addTool 里拦
            JsonNode incoming = validateHttpConfig(request.getHttpConfig());
            storedHttpConfig = encryptHttpConfig(mergeEmptyHeaderValues(incoming, tool.getHttpConfig()));
        }

        tool.setName(request.getName().trim());
        tool.setDescription(request.getDescription());
        tool.setParameters(request.getParameters());
        tool.setOutputSchema(request.getOutputSchema());
        tool.setHttpConfig(storedHttpConfig);
        tool.setUpdatedAt(LocalDateTime.now());
        toolMapper.updateById(tool);
        return getPluginDetail(pluginId);
    }

    @Override
    public PluginDetailVO updateToolStatus(String pluginId, String toolId, String status) {
        getPluginOrThrow(pluginId);
        PluginToolEntity tool = requireTool(pluginId, toolId);

        if (isBuiltinTool(tool) && "disabled".equals(status)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "内置工具由平台维护，不可停用");
        }

        toolMapper.update(null, new LambdaUpdateWrapper<PluginToolEntity>()
                .eq(PluginToolEntity::getId, tool.getId())
                .isNull(PluginToolEntity::getDeletedAt)
                .set(PluginToolEntity::getStatus, status)
                .set(PluginToolEntity::getUpdatedAt, LocalDateTime.now()));
        return getPluginDetail(pluginId);
    }

    @Override
    public void deleteTool(String pluginId, String toolId) {
        getPluginOrThrow(pluginId);
        PluginToolEntity tool = requireTool(pluginId, toolId);

        if (isBuiltinTool(tool)) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "内置工具由平台维护，不可删除");
        }

        LocalDateTime now = LocalDateTime.now();
        // 只软删这一行，不动插件本身：同一插件下的其它工具要继续可用。
        // 不在这里检查评测数据集 / 工作流节点对 toolCode 的字符串引用 ——
        // 那两类数据在别的模块里，跨模块直连 Mapper 违反依赖方向；
        // 删除后它们执行时会报「未知工具」，是用户自己删的合理后果。
        toolMapper.update(null, new LambdaUpdateWrapper<PluginToolEntity>()
                .eq(PluginToolEntity::getId, tool.getId())
                .isNull(PluginToolEntity::getDeletedAt)
                .set(PluginToolEntity::getDeletedAt, now)
                .set(PluginToolEntity::getUpdatedAt, now));

        log.info("工具已软删除: pluginId={}, toolId={}, code={}, type={}",
                pluginId, tool.getId(), tool.getCode(), tool.getType());
    }

    @Override
    public Map<String, Object> testTool(String pluginId, String toolId, TestToolRequestDTO request) {
        PluginEntity plugin = getPluginOrThrow(pluginId);
        PluginToolEntity tool = requireTool(pluginId, toolId);
        validateArgs(tool, request.getArgs());

        // 🔴不再返回 mock 假数据，走真实执行链路
        String traceId = TraceIdContext.newTraceId();
        String toolCallId = "tc_test_" + System.currentTimeMillis();

        ToolInvokeVO vo = invokeTool(pluginId, tool.getCode(), request.getArgs(),
                traceId, toolCallId, null, "manual");

        Map<String, Object> result = new HashMap<>();
        result.put("toolCallId", vo.toolCallId());
        result.put("success", vo.success());
        result.put("data", vo.data());
        result.put("error", vo.error());
        result.put("durationMs", vo.durationMs());

        return result;
    }

    // ==================== 正式执行（写流水） ====================
    @Override
    public ToolInvokeVO invokeTool(String pluginId, String toolCode, JsonNode args,
                                   String traceId, String toolCallId, String agentId) {
        return invokeTool(pluginId, toolCode, args, traceId, toolCallId, agentId, null);
    }

    @Override
    public ToolInvokeVO invokeTool(String pluginId, String toolCode, JsonNode args,
                                   String traceId, String toolCallId, String agentId,
                                   String callerSource) {
        Long agentIdVal = null;
        if (agentId != null && !agentId.isBlank()) {
            try {
                agentIdVal = Long.valueOf(agentId);
            } catch (NumberFormatException e) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "agentId 格式非法: " + agentId);
            }
        }

        Long pluginIdVal;
        try {
            pluginIdVal = Long.valueOf(pluginId);
        } catch (NumberFormatException e) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "pluginId 格式非法: " + pluginId);
        }

        // 归属校验③：agentId 由请求方自带，HTTP 入口处是用户可任意填的。
        // 不校验就等于「谁都能拿别人的 Agent 身份写工具流水」，审计与配额统计全部失真。
        // 必须在 insert 流水之前校验，否则一条越权请求还会留下一条脏流水。
        assertAgentOwnedByCurrentUser(agentIdVal);

        // 频率闸放在写流水之前：被限流拒掉的调用不该在流水里落一行 failed，
        // 否则看板会把「保护性拒绝」当成工具故障，成功率被稀释、排障时误判。
        // 同理也不占用窗口名额（拒绝本身不计入），恢复正常后不用再等一个窗口。
        pluginRateLimiter.acquire(pluginIdVal, toolCode);

        long startTime = System.currentTimeMillis();
        // 重试次数由监听器累加：重试过的调用耗时天然偏高，不记次数就分不清
        // 「工具本身慢」和「第一次连不上、第二次才成功」
        AtomicInteger retries = new AtomicInteger();
        PluginInvocationEntity invocation = new PluginInvocationEntity();
        invocation.setPluginId(pluginIdVal);
        invocation.setAgentId(agentIdVal);
        invocation.setTraceId(traceId);
        invocation.setToolCallId(toolCallId);
        invocation.setToolCode(toolCode);
        invocation.setStatus("running");
        invocation.setCallerSource(normalizeCallerSource(callerSource, agentIdVal));
        // 旁路归因，取不到就留空：调度线程与内部服务通道没有用户身份，
        // 不能因为「没有登录用户」把一次正常调用判失败
        invocation.setCallerUserId(CurrentUserHolder.currentUserIdOrNull());
        invocation.setRetryCount(0);
        // 入参可能是整段上游输出（HTTP 节点、大 JSON），落库前压到 100KB；
        // 超限时换成截断标记对象，流水详情仍能判断「这份参数不全」
        invocation.setArgsSummary(JsonTruncator.truncate(args));
        invocation.setStartedAt(LocalDateTime.now());
        invocationMapper.insert(invocation);

        String pythonUrl = null;
        try {
            PluginToolEntity tool = toolMapper.selectOne(new LambdaQueryWrapper<PluginToolEntity>()
                    .eq(PluginToolEntity::getPluginId, pluginIdVal)
                    .eq(PluginToolEntity::getCode, toolCode)
                    .eq(PluginToolEntity::getStatus, "active")
                    .isNull(PluginToolEntity::getDeletedAt));
            if (tool == null) throw new BusinessException(ErrorCode.NOT_FOUND, "该插件下工具不存在");

            validateArgs(tool, args);

            String base = aiBaseUrl == null ? "" : aiBaseUrl.trim();
            while (base.endsWith("/")) {
                base = base.substring(0, base.length() - 1);
            }
            pythonUrl = base + "/ai/tools/" + toolCode + "/invoke";

            Map<String, Object> requestBody = new HashMap<>();
            requestBody.put("args", objectMapper.convertValue(args, Map.class));
            // 只有自定义工具下发 definition：内置工具的定义就在 Python 的注册表里，
            // 多传一份会让人误以为两边都可能生效，改线上行为时无法判断以谁为准。
            // 这里必须先 decrypt：库里存的是密文，直接把 httpConfig 丢给下游
            // 会把密文当成 API Key 发到第三方。
            if (TOOL_TYPE_HTTP.equals(tool.getType())) {
                JsonNode plain = decryptHttpConfig(tool.getHttpConfig());
                requestBody.put("definition", objectMapper.convertValue(plain, Map.class));
            }

            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.set("X-Trace-Id", traceId);
            headers.set("X-Service-Token", resolveInternalToken());
            HttpEntity<Map<String, Object>> entity = new HttpEntity<>(requestBody, headers);

            // 只有传输层失败才重试（连不上、读超时、连接重置）；工具返回
            // success=false 属于业务失败，重试只会把错误放大，这里原样往外抛
            // invokeUrl 是 final 中转：pythonUrl 在外层被赋过初始值 null，
            // 不能直接在 lambda 里引用（非 effectively final）
            final String invokeUrl = pythonUrl;
            @SuppressWarnings("unchecked")
            Map<String, Object> response = PluginInvokeRetrier.execute(
                    () -> restTemplate.postForObject(invokeUrl, entity, Map.class),
                    pluginMaxAttempts,
                    pluginRetryBackoffMs,
                    (attempt, attempts, cause, sleepMs) -> {
                        retries.incrementAndGet();
                        log.warn("插件调用将重试 toolCode={} attempt={}/{} backoffMs={} reason={}",
                                toolCode, attempt, attempts, sleepMs, cause.toString());
                    });

            long duration = System.currentTimeMillis() - startTime;

            // 🔴 流水状态由「工具是否真的成功」决定，而不是「HTTP 有没有回来」。
            // Python 侧工具执行失败时仍然回 200 + {success:false, error:...}，
            // 旧实现无条件先写 success 再返回 success=false，导致所有失败调用
            // 在链路追踪/统计里都是「成功」，排障时完全看不出工具挂过。
            ToolInvokeVO vo = (response == null)
                    ? null
                    : objectMapper.convertValue(response, ToolInvokeVO.class);
            boolean succeeded = vo != null && Boolean.TRUE.equals(vo.success());

            invocation.setStatus(succeeded ? "success" : "failed");
            invocation.setDurationMs((int) duration);
            // 流水里只存摘要：小工具返回整段没问题，但 HTTP 类工具能回几百 KB，
            // 整段入库会让流水表迅速膨胀；返回值本身仍完整给调用方
            if (response != null) invocation.setOutputSummary(JsonTruncator.truncate(objectMapper.valueToTree(response)));
            if (!succeeded) {
                String error = (vo == null) ? "Python 返回为空" : String.valueOf(vo.error());
                invocation.setErrorSummary(safeSubstring(error, 1000));
            }
            invocation.setFinishedAt(LocalDateTime.now());
            invocation.setRetryCount(retries.get());
            invocationMapper.updateById(invocation);

            if (vo == null) {
                return new ToolInvokeVO(toolCallId, false, null, "Python 返回为空", (int) duration);
            }
            return new ToolInvokeVO(toolCallId, vo.success(), vo.data(), vo.error(), (int) duration);
        } catch (BusinessException e) {
            long duration = System.currentTimeMillis() - startTime;
            invocation.setStatus("failed");
            invocation.setDurationMs((int) duration);
            // 🔴 安全截断
            invocation.setErrorSummary(safeSubstring(e.getMessage(), 1000));
            invocation.setFinishedAt(LocalDateTime.now());
            invocation.setRetryCount(retries.get());
            invocationMapper.updateById(invocation);
            throw e;
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - startTime;
            invocation.setStatus("failed");
            invocation.setDurationMs((int) duration);
            String reason = "url=" + pythonUrl + " cause=" + e.getClass().getSimpleName()
                    + ": " + e.getMessage();
            // 🔴 安全截断
            invocation.setErrorSummary(safeSubstring(reason, 1000));
            invocation.setFinishedAt(LocalDateTime.now());
            invocation.setRetryCount(retries.get());
            invocationMapper.updateById(invocation);
            return new ToolInvokeVO(toolCallId, false, null, "Java调Python失败(" + reason + ")", 0);
        }
    }

    /**
     * 归一化调用来源。
     *
     * <p>入口没传时按「有没有 agentId」兜底成 agent，其余记 unknown 而不是猜前缀：
     * 猜错会让统计口径悄悄偏移，宁可显示 unknown 让人一眼看出「这个入口还没声明来源」。
     */
    private String normalizeCallerSource(String callerSource, Long agentId) {
        if (callerSource != null && !callerSource.isBlank()) {
            return callerSource.trim().toLowerCase();
        }
        return agentId == null ? "unknown" : "agent";
    }

    // ==================== 工具 code 解析 ====================
    @Override
    public Long getPluginIdByCode(String pluginCode) {
        if (pluginCode == null || pluginCode.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "plugin_code 不能为空");
        }
        PluginEntity plugin = pluginMapper.selectOne(new LambdaQueryWrapper<PluginEntity>()
                .eq(PluginEntity::getCode, pluginCode)
                .isNull(PluginEntity::getDeletedAt)
                .last("LIMIT 1"));
        if (plugin == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "插件不存在: " + pluginCode);
        }
        return plugin.getId();
    }

    @Override
    public String getToolCodeByPluginAndCode(Long pluginId, String toolCode, String fullToolCode) {
        if (pluginId == null) throw new BusinessException(ErrorCode.PARAM_INVALID, "pluginId 不能为空");
        if (toolCode == null || toolCode.isBlank()) throw new BusinessException(ErrorCode.PARAM_INVALID, "tool_code 不能为空");

        PluginToolEntity tool = toolMapper.selectOne(new LambdaQueryWrapper<PluginToolEntity>()
                .eq(PluginToolEntity::getPluginId, pluginId)
                .eq(PluginToolEntity::getCode, fullToolCode)
                .eq(PluginToolEntity::getStatus, "active")
                .isNull(PluginToolEntity::getDeletedAt)
                .last("LIMIT 1"));

        if (tool == null && !toolCode.contains("__")) {
            // 🔴 必须显式排序再 LIMIT 1：原来的写法在「code 恰好等于 toolCode」
            // 和「code 以 toolCode__ 开头」同时命中时，返回哪条由数据库决定，
            // 同一个工作流两次运行可能解析到不同工具。按 code 升序后
            // 短名（精确命中）天然排在前面，结果稳定且符合直觉。
            tool = toolMapper.selectOne(new LambdaQueryWrapper<PluginToolEntity>()
                    .eq(PluginToolEntity::getPluginId, pluginId)
                    .eq(PluginToolEntity::getStatus, "active")
                    .isNull(PluginToolEntity::getDeletedAt)
                    .and(w -> w.eq(PluginToolEntity::getCode, toolCode)
                            .or()
                            .likeRight(PluginToolEntity::getCode, toolCode + "__"))
                    .orderByAsc(PluginToolEntity::getCode)
                    .last("LIMIT 1"));
        }

        if (tool == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "该插件下工具不存在: " + toolCode);
        }
        return tool.getCode();
    }

    /**
     * 按 toolCode 反查所属插件。
     *
     * <p>原实现是 {@code selectOne + LIMIT 1}：同名工具挂在多个插件下时
     * （例如 weather 与 weather_02 都可能有 get_weather），返回哪个由数据库
     * 自由决定，同一次运行两次结果都可能不一样 —— 工具可能被派到另一个插件，
     * 甚至派到已下线的插件上。
     *
     * <p>现在改为：只认「工具与插件都处于 active」的候选，按插件 id 升序稳定排序；
     * 若确实存在多个候选，直接报错要求调用方带上 pluginId，
     * 不再替调用方猜一个。
     */
    @Override
    public Long getPluginIdByToolCode(String toolCode) {
        if (toolCode == null || toolCode.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "toolCode 不能为空");
        }

        List<PluginToolEntity> tools = toolMapper.selectList(new LambdaQueryWrapper<PluginToolEntity>()
                .eq(PluginToolEntity::getCode, toolCode)
                .eq(PluginToolEntity::getStatus, "active")
                .isNull(PluginToolEntity::getDeletedAt)
                .orderByAsc(PluginToolEntity::getPluginId));
        if (CollectionUtils.isEmpty(tools)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "未知工具: " + toolCode);
        }

        // 过滤掉插件本体已下线/已删除的候选
        List<Long> pluginIds = tools.stream()
                .map(PluginToolEntity::getPluginId)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
        List<Long> usable = pluginMapper.selectBatchIds(pluginIds).stream()
                .filter(p -> p.getDeletedAt() == null && "active".equals(p.getStatus()))
                .map(PluginEntity::getId)
                .sorted()
                .collect(Collectors.toList());

        if (usable.isEmpty()) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "工具所属插件不存在或已下线: " + toolCode);
        }
        if (usable.size() > 1) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "工具 " + toolCode + " 在多个插件下同时存在，请显式指定 pluginId");
        }
        return usable.get(0);
    }

    // ==================== 【核心E Agent调度内部调用】 ====================
    @Override
    public List<Map<String, Object>> getToolsByPluginIds(List<Long> pluginIds) {
        if (CollectionUtils.isEmpty(pluginIds)) {
            return new ArrayList<>();
        }

        LambdaQueryWrapper<PluginToolEntity> wrapper = new LambdaQueryWrapper<PluginToolEntity>();
        wrapper.in(PluginToolEntity::getPluginId, pluginIds)
                .eq(PluginToolEntity::getStatus, "active")
                .isNull(PluginToolEntity::getDeletedAt);

        List<PluginToolEntity> toolList = toolMapper.selectList(wrapper);
        if (CollectionUtils.isEmpty(toolList)) {
            return new ArrayList<>();
        }

        List<Long> realPluginIdList = toolList.stream()
                .map(PluginToolEntity::getPluginId)
                .distinct()
                .collect(Collectors.toList());

        Map<Long, PluginEntity> pluginMap = pluginMapper.selectBatchIds(realPluginIdList)
                .stream()
                .filter(p -> "active".equals(p.getStatus()) && p.getDeletedAt() == null)
                .collect(Collectors.toMap(PluginEntity::getId, p -> p));

        List<Map<String, Object>> result = new ArrayList<>();
        for (PluginToolEntity tool : toolList) {
            PluginEntity plugin = pluginMap.get(tool.getPluginId());
            if (plugin == null) {
                continue;
            }

            Map<String, Object> map = new HashMap<>();
            map.put("pluginId", plugin.getId());
            map.put("pluginCode", plugin.getCode());
            map.put("pluginName", plugin.getName());
            map.put("toolId", tool.getId());
            map.put("toolCode", tool.getCode());
            map.put("toolName", tool.getName());

            map.put("description", tool.getDescription() != null ? tool.getDescription() : "");
            map.put("parameters", toParametersMap(tool.getParameters()));
            result.add(map);
        }
        return result;
    }

    /**
     * 将 JsonNode 类型的 parameters 转为 Map，确保返回给大模型的类型是纯粹的 Map
     */
    private Object toParametersMap(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode() || node.isEmpty()) {
            return new HashMap<String, Object>();
        }
        if (!node.isObject()) {
            return new HashMap<String, Object>();
        }
        return objectMapper.convertValue(node, new TypeReference<Map<String, Object>>() {});
    }

    // ==================== 私有工具方法 ====================

    // 🔴 新增安全截断方法
    private String safeSubstring(String str, int maxLength) {
        if (str == null) return null;
        return str.length() > maxLength ? str.substring(0, maxLength) : str;
    }

    /**
     * 取内部通道令牌；未配置时返回空串并打 warn。
     *
     * 与 {@code LlmNodeExecutor} 保持同一口径：令牌缺失属部署配置问题，
     * 由启动期校验兜底；这里只保证不把 null 塞进请求头。
     */
    private String resolveInternalToken() {
        if (internalToken == null || internalToken.isBlank()) {
            log.warn("内部通道令牌未配置（minicoze.internal.token / AGENT_INTERNAL_TOKEN），"
                    + "工具调用预计返回 401");
            return "";
        }
        return internalToken;
    }

    /**
     * 校验 {@code agentId} 属于当前登录用户。
     *
     * <p>背景：{@code /tools/{pluginId}/{toolCode}/invoke} 的 agentId 来自请求体，
     * 服务端此前完全照单接收。任何登录用户都能带上别人的 agentId 调用工具，
     * 造成两类后果：插件流水把消耗记到别人的 Agent 上（统计失真），
     * 以及「以为在替某个 Agent 执行」的越权错觉。
     *
     * <p>放行规则：
     * <ul>
     *   <li>agentId 为空 —— 不涉及 Agent 归因，无需校验；</li>
     *   <li>当前线程没有用户身份（工作流运行线程、内部服务通道的进程内调用）——
     *       这类调用不经过 HTTP 边界，agentId 不是外部可控输入，按可信路径处理；</li>
     *   <li>有用户身份 —— 必须是该 Agent 的创建者，否则 40300。</li>
     * </ul>
     */
    private void assertAgentOwnedByCurrentUser(Long agentId) {
        if (agentId == null) return;

        Long currentUserId = currentUserIdOrNull();
        if (currentUserId == null) return;

        AgentEntity agent = agentMapper.selectActiveById(agentId);
        if (agent == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "agent 不存在: " + agentId);
        }
        if (!currentUserId.equals(agent.getCreatedBy())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "无权以该 agent 身份调用工具");
        }
    }

    /**
     * 当前请求的用户 id；无用户身份（未登录、后台线程、内部服务通道）返回 null。
     *
     * 与 {@link CurrentUserHolder#requireUserId()} 的区别：那是「必须登录」的硬校验，
     * 这里只是给归属判断取一个可选身份，不能因为拿不到就抛 401
     * —— 工作流运行线程本来就没有 SecurityContext。
     */
    private Long currentUserIdOrNull() {
        if (CurrentUserHolder.isInternalService()) return null;
        String principal = CurrentUserHolder.currentUsername();
        if (principal == null || principal.isBlank()) return null;
        try {
            return Long.valueOf(principal);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private PluginToolEntity requireTool(String pluginId, String toolId) {
        if (pluginId == null || pluginId.isBlank()) throw new BusinessException(ErrorCode.PARAM_INVALID, "pluginId 不能为空");
        if (toolId == null || toolId.isBlank()) throw new BusinessException(ErrorCode.PARAM_INVALID, "toolId 不能为空");

        PluginToolEntity tool;
        // 刻意不按 status 过滤。这里最初写了 eq(status, "active")，后果是
        // 工具一旦停用，编辑 / 再启用 / 删除三个入口同时 404，停用成了单向门，
        // 用户只能删掉重配。active 是「对 Agent 可见」，不是「可管理」。
        try {
            tool = toolMapper.selectOne(new LambdaQueryWrapper<PluginToolEntity>()
                    .eq(PluginToolEntity::getPluginId, Long.valueOf(pluginId))
                    .eq(PluginToolEntity::getId, Long.valueOf(toolId))
                    .isNull(PluginToolEntity::getDeletedAt));
        } catch (NumberFormatException e) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "pluginId 或 toolId 格式非法");
        }
        if (tool == null) throw new BusinessException(ErrorCode.NOT_FOUND, "工具不存在或不属于该插件");
        return tool;
    }

    /**
     * 入参校验统一交给 PluginArgsValidator。
     *
     * <p>原来的实现只检查 required，类型不看 —— 传 {"city": 123} 也会发到 Python，
     * 最后由工具自己抛错，流水里记成一次「工具执行失败」。抽出去之后
     * 必填 / 类型 / 枚举三件事一处维护，也能脱离 Spring 直接写单测。
     */
    private void validateArgs(PluginToolEntity tool, JsonNode args) {
        PluginArgsValidator.validate(tool.getParameters(), args);
    }

    private PluginEntity getPluginOrThrow(String idStr) {
        PluginEntity entity = pluginMapper.selectById(parsePluginId(idStr));
        // 归属校验②：已删除/已禁用一律按「不存在」处理，不向调用方区分
        // 「没有这个插件」和「这个插件被平台下线了」，避免探测平台配置状态
        if (entity == null || entity.getDeletedAt() != null || !"active".equals(entity.getStatus())) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "插件不存在");
        }
        return entity;
    }

    /**
     * 删除专用的取回：只把「查不到」和「已经删过」算不存在。
     *
     * 不能复用 getPluginOrThrow：它把已停用也当成不存在，于是停用的自建插件删不掉，
     * 「停用」就成了单向门，用户只能让自己建的东西一直留在库里。
     */
    private PluginEntity requireNotDeleted(String idStr) {
        PluginEntity entity = pluginMapper.selectById(parsePluginId(idStr));
        if (entity == null || entity.getDeletedAt() != null) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "插件不存在或已删除");
        }
        return entity;
    }

    private Long parsePluginId(String idStr) {
        if (idStr == null || idStr.isBlank()) throw new BusinessException(ErrorCode.PARAM_INVALID, "pluginId 不能为空");
        try {
            return Long.valueOf(idStr);
        } catch (NumberFormatException e) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "pluginId 格式非法");
        }
    }

    /**
     * 拒绝占用内置插件命名空间。
     *
     * 命中规则：code 等于保留字，或以「保留字_ / 保留字__」开头。
     * 例如 {@code system}、{@code system_evil}、{@code system__shadow} 全部拒绝，
     * 而 {@code systematic} 这种恰好同前缀的普通名字仍然放行。
     */
    private void assertPluginCodeNotReserved(String code) {
        if (code == null || code.isBlank()) return;
        String normalized = code.trim().toLowerCase();
        for (String prefix : RESERVED_PLUGIN_CODE_PREFIXES) {
            if (normalized.equals(prefix)
                    || normalized.startsWith(prefix + "_")
                    || normalized.startsWith(prefix + "__")) {
                throw new BusinessException(ErrorCode.FORBIDDEN,
                        "插件 code 使用了平台保留命名空间: " + prefix + "，请换一个前缀");
            }
        }
    }

    // ==================== 自定义 HTTP 工具 ====================

    /**
     * 归一化工具类型。
     *
     * 不传按 builtin：升级前的请求体里没有 type 字段，默认成 builtin
     * 才能让老前端的行为和改造前完全一致，不会突然多出一批"配置为空的 http 工具"。
     */
    private String normalizeToolType(String raw) {
        if (raw == null || raw.isBlank()) {
            return TOOL_TYPE_BUILTIN;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        if (!TOOL_TYPE_BUILTIN.equals(normalized) && !TOOL_TYPE_HTTP.equals(normalized)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "工具类型只能是 builtin 或 http");
        }
        return normalized;
    }

    /**
     * 自定义工具不得占用内置工具名。
     *
     * 工具名解析（getPluginIdByToolCode）是按裸 code 全局反查的，一旦自建工具
     * 也叫 get_weather，就会和 weather 插件下的那条形成两个候选，
     * 解析直接抛"请在多个插件中显式指定"。建的时候不拦，用户要到调用时才看到报错。
     */
    private void assertCodeNotShadowBuiltin(String code) {
        if (code == null) return;
        if (BUILT_IN_TOOLS.contains(code.trim())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "工具编码 " + code.trim() + " 已被内置工具占用，请换一个名字");
        }
    }

    /**
     * 校验并归一化 httpConfig。
     *
     * 返回的是副本而不是原对象：method 要补默认值、url 要去首尾空格，
     * 直接改入参会让调用方手里的 DTO 和落库内容不一致，出问题难对照。
     */
    private JsonNode validateHttpConfig(JsonNode config) {
        if (config == null || config.isNull() || !config.isObject()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "自定义 HTTP 工具必须提供 httpConfig，至少包含 url 与 method");
        }

        String url = textOf(config, "url");
        if (url == null || url.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "httpConfig.url 不能为空");
        }
        String trimmedUrl = url.trim();
        String lowerUrl = trimmedUrl.toLowerCase(Locale.ROOT);
        if (!lowerUrl.startsWith("http://") && !lowerUrl.startsWith("https://")) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "httpConfig.url 必须以 http:// 或 https:// 开头");
        }
        assertUrlNotPrivate(trimmedUrl);

        String method = textOf(config, "method");
        String normalizedMethod = (method == null || method.isBlank())
                ? "GET"
                : method.trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_HTTP_METHODS.contains(normalizedMethod)) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "httpConfig.method 只支持 " + String.join(" / ", ALLOWED_HTTP_METHODS));
        }

        JsonNode headers = config.get("headers");
        if (headers != null && !headers.isNull()) {
            if (!headers.isObject()) {
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "httpConfig.headers 必须是键值对象，例如 {\"Authorization\":\"Bearer xxx\"}");
            }
            if (headers.size() > 20) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "httpConfig.headers 最多 20 个");
            }
        }

        assertStringArray(config, "queryParams");
        assertStringArray(config, "bodyParams");

        JsonNode timeout = config.get("timeoutMs");
        if (timeout != null && !timeout.isNull()) {
            if (!timeout.isNumber()) {
                throw new BusinessException(ErrorCode.PARAM_INVALID, "httpConfig.timeoutMs 必须是数字");
            }
            int ms = timeout.asInt();
            // 上限必须是 20000：Java 侧 RestTemplate 的读超时就是 20s，
            // 工具自己声明更长没有意义 —— 外层到点先放弃，流水记 failed，
            // 而请求其实还在第三方那边跑，事后对不上账。
            if (ms < 1000 || ms > 20000) {
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "httpConfig.timeoutMs 必须在 1000 ~ 20000 之间");
            }
        }

        ObjectNode normalized = ((ObjectNode) config).deepCopy();
        normalized.put("url", trimmedUrl);
        normalized.put("method", normalizedMethod);
        return normalized;
    }

    /**
     * 拦截指向本机 / 内网的地址。
     *
     * 工具的 url 是服务端去请求的，用户填一个 127.0.0.1 或云厂商的
     * 169.254.169.254，平台就成了替他访问内网的跳板（SSRF）。
     * 放在创建期拦而不是调用期拦：创建期能说清"这个地址不允许"，
     * 调用期只会表现为一次莫名其妙的执行失败。
     *
     * 只做主机名前缀匹配，不做 DNS 解析。域名解析到内网（DNS rebinding）
     * 这一层拦不住，属于已知残余风险，真正的兜底在出网侧（安全组 / 出口代理）。
     */
    private void assertUrlNotPrivate(String url) {
        if (allowPrivateNetwork) {
            return;
        }
        String host;
        try {
            host = java.net.URI.create(url).getHost();
        } catch (IllegalArgumentException e) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "httpConfig.url 不是合法的 URL");
        }
        if (host == null || host.isBlank()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID, "httpConfig.url 缺少域名");
        }
        String lowerHost = host.toLowerCase(Locale.ROOT);
        boolean blocked = false;
        for (String prefix : PRIVATE_HOST_PREFIXES) {
            if (lowerHost.startsWith(prefix)) {
                blocked = true;
                break;
            }
        }
        // 172.16.0.0 ~ 172.31.255.255 是私网，无法用简单前缀表示，单独判
        if (!blocked && lowerHost.startsWith("172.")) {
            String[] parts = lowerHost.split("\\.");
            if (parts.length > 1) {
                try {
                    int second = Integer.parseInt(parts[1]);
                    blocked = second >= 16 && second <= 31;
                } catch (NumberFormatException ignored) {
                    blocked = false;
                }
            }
        }
        if (blocked) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "不允许请求本机或内网地址（" + host + "）。本地联调请让后端开启 "
                            + "minicoze.plugin.http.allow-private-network");
        }
    }

    private void assertStringArray(JsonNode config, String field) {
        JsonNode node = config.get(field);
        if (node == null || node.isNull()) {
            return;
        }
        if (!node.isArray()) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "httpConfig." + field + " 必须是字符串数组");
        }
        for (JsonNode item : node) {
            if (!item.isTextual()) {
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "httpConfig." + field + " 必须是字符串数组");
            }
        }
    }

    /**
     * 把 headers 的每个值加密后落库。
     *
     * 为什么全量加密而不是只挑 Authorization：哪些 header 算"密钥"没有客观标准
     * （X-Api-Key / X-Token / Cookie 都可能是），逐个判断必然漏，漏一个就是明文密钥入库。
     * 全部加密的代价只是几条无用密文，换来的是"不可能漏"。
     */
    private JsonNode encryptHttpConfig(JsonNode config) {
        ObjectNode copy = ((ObjectNode) config).deepCopy();
        JsonNode headers = copy.get("headers");
        if (headers == null || !headers.isObject() || headers.isEmpty()) {
            return copy;
        }
        ObjectNode encrypted = objectMapper.createObjectNode();
        headers.fields().forEachRemaining(entry -> {
            JsonNode rawValue = entry.getValue();
            String value = rawValue == null || rawValue.isNull() ? "" : rawValue.asText("");
            if (value.isEmpty()) {
                return;
            }
            ApiKeyCryptoService.EncryptedApiKey enc = apiKeyCryptoService.encrypt(value);
            ObjectNode holder = objectMapper.createObjectNode();
            holder.put("cipher", enc.cipher());
            holder.put("iv", enc.iv());
            encrypted.set(entry.getKey(), holder);
        });
        copy.set("headers", encrypted);
        return copy;
    }

    /**
     * 还原 headers 明文，仅供发往 Python 执行器的那一次请求使用。
     *
     * 任何出参路径都不能调用本方法（见 maskHttpConfig）。
     */
    private JsonNode decryptHttpConfig(JsonNode stored) {
        if (stored == null || stored.isNull() || !stored.isObject()) {
            return null;
        }
        ObjectNode copy = ((ObjectNode) stored).deepCopy();
        JsonNode headers = copy.get("headers");
        if (headers == null || !headers.isObject()) {
            return copy;
        }
        ObjectNode plain = objectMapper.createObjectNode();
        headers.fields().forEachRemaining(entry -> {
            JsonNode holder = entry.getValue();
            if (holder != null && holder.isObject()
                    && holder.hasNonNull("cipher") && holder.hasNonNull("iv")) {
                plain.put(entry.getKey(), apiKeyCryptoService.decrypt(
                        holder.get("cipher").asText(), holder.get("iv").asText()));
            } else if (holder != null && holder.isTextual()) {
                // 兼容手写 SQL 导入的未加密配置；正常流程不会产生这种行
                plain.put(entry.getKey(), holder.asText());
            }
        });
        copy.set("headers", plain);
        return copy;
    }

    /**
     * 出参用的掩码版本：只保留 header 名，值统一替换成固定占位。
     *
     * 前端据此展示"配了哪些请求头"，但不回显明文 —— 这个详情接口任何登录用户都能打，
     * 回明文等于把用户自己填的 API Key 广播给所有同事。
     */
    private JsonNode maskHttpConfig(JsonNode stored) {
        if (stored == null || stored.isNull() || !stored.isObject()) {
            return null;
        }
        ObjectNode copy = ((ObjectNode) stored).deepCopy();
        JsonNode headers = copy.get("headers");
        if (headers == null || !headers.isObject()) {
            return copy;
        }
        ObjectNode masked = objectMapper.createObjectNode();
        headers.fieldNames().forEachRemaining(name -> masked.put(name, "******"));
        copy.set("headers", masked);
        return copy;
    }

    /**
     * 是否平台维护的内置插件。
     */
    private boolean isBuiltinPlugin(PluginEntity plugin) {
        return "builtin".equals(plugin.getType());
    }

    /**
     * 是否平台维护的内置工具。
     *
     * 两个条件任一成立即算：type 标记（V2.10.0 起才有值），或 code 命中内置白名单。
     * 只判 type 会漏掉 V2.10.0 之前的存量行 —— 那批行 type 是 NULL，
     * 但它们全都是内置工具，漏判等于把平台能力开放给任何登录用户删除。
     */
    private boolean isBuiltinTool(PluginToolEntity tool) {
        if (TOOL_TYPE_BUILTIN.equals(tool.getType())) {
            return true;
        }
        return tool.getCode() != null && BUILT_IN_TOOLS.contains(tool.getCode().trim());
    }

    /**
     * 编辑请求头时的「空值即保留原值」。
     *
     * 详情接口回显的 header 值一律是掩码，前端编辑时不回填明文，
     * 因此用户只改超时、不动请求头时提交上来的是空串。把空串当新值落库，
     * 等于用户"改个超时"就顺手把自己的 API Key 清空了。
     *
     * 约定：值为空串 → 保留库里那一份；值非空 → 覆盖；
     * key 整体不出现 → 删除这个请求头（前端删掉一行就是不发这个键）。
     */
    private JsonNode mergeEmptyHeaderValues(JsonNode incoming, JsonNode stored) {
        if (incoming == null || !incoming.isObject()) {
            return incoming;
        }
        ObjectNode copy = ((ObjectNode) incoming).deepCopy();
        JsonNode headers = copy.get("headers");
        if (headers == null || !headers.isObject() || headers.isEmpty()) {
            return copy;
        }
        Map<String, String> previous = previousHeaderPlainValues(stored);
        ObjectNode merged = objectMapper.createObjectNode();
        headers.fields().forEachRemaining(entry -> {
            JsonNode rawValue = entry.getValue();
            String value = rawValue == null || rawValue.isNull() ? "" : rawValue.asText("");
            if (value.isEmpty() && previous.containsKey(entry.getKey())) {
                merged.put(entry.getKey(), previous.get(entry.getKey()));
            } else {
                merged.put(entry.getKey(), value);
            }
        });
        copy.set("headers", merged);
        return copy;
    }

    /** 取库里已存请求头明文，供「空值即保留」使用；仅内存中转，不落任何出参 */
    private Map<String, String> previousHeaderPlainValues(JsonNode stored) {
        Map<String, String> values = new HashMap<>();
        JsonNode plain = decryptHttpConfig(stored);
        if (plain == null || !plain.isObject()) {
            return values;
        }
        JsonNode headers = plain.get("headers");
        if (headers != null && headers.isObject()) {
            headers.fields().forEachRemaining(
                    entry -> values.put(entry.getKey(), entry.getValue().asText("")));
        }
        return values;
    }

    private String textOf(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return (value == null || value.isNull()) ? null : value.asText();
    }

    private PluginVO toVO(PluginEntity entity) {
        return new PluginVO(entity.getId(), entity.getName(), entity.getCode(),
                entity.getDescription(), entity.getIcon(), entity.getType(),
                entity.getStatus(), entity.getCreatedAt());
    }

    private PluginDetailVO toDetailVO(PluginEntity entity, List<PluginToolEntity> tools) {
        List<PluginToolVO> toolVOs = tools.stream().map(t ->
                new PluginToolVO(
                        t.getId(),
                        t.getPluginId(),
                        t.getName(),
                        t.getCode(),
                        t.getDescription(),
                        t.getParameters(),
                        t.getOutputSchema(),
                        // 存量行类型是 NULL（V2.10.0 之前创建），一律按内置处理：
                        // 那批工具本来就只可能是内置的，回 null 会让前端类型标签空着
                        t.getType() == null ? TOOL_TYPE_BUILTIN : t.getType(),
                        maskHttpConfig(t.getHttpConfig()),
                        t.getStatus()
                )
        ).collect(Collectors.toList());

        return new PluginDetailVO(
                entity.getId(),
                entity.getName(),
                entity.getCode(),
                entity.getDescription(),
                entity.getIcon(),
                entity.getType(),
                entity.getStatus(),
                entity.getCreatedAt(),
                toolVOs
        );
    }
}