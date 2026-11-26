package com.minicoze.server.plugin.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.core.type.TypeReference;
import com.minicoze.server.agent.entity.AgentEntity;
import com.minicoze.server.agent.mapper.AgentMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.support.JsonTruncator;
import com.minicoze.server.plugin.dto.CreatePluginRequestDTO;
import com.minicoze.server.plugin.dto.CreatePluginToolRequestDTO;
import com.minicoze.server.plugin.dto.TestToolRequestDTO;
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

    public PluginServiceImpl(PluginMapper pluginMapper, PluginToolMapper toolMapper,
                             PluginInvocationMapper invocationMapper, AgentMapper agentMapper,
                             ObjectMapper objectMapper, PluginRateLimiter pluginRateLimiter) {
        this.pluginMapper = pluginMapper;
        this.toolMapper = toolMapper;
        this.invocationMapper = invocationMapper;
        this.agentMapper = agentMapper;
        this.objectMapper = objectMapper;
        this.pluginRateLimiter = pluginRateLimiter;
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

        Long count = pluginMapper.selectCount(new LambdaQueryWrapper<PluginEntity>()
                .eq(PluginEntity::getCode, request.getCode()));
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

        // 核心拦截：一期暂不支持自定义工具，仅支持白名单内置工具
        if (!BUILT_IN_TOOLS.contains(request.getCode())) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "一期系统暂不支持自定义工具，仅支持内置工具");
        }

        Long count = toolMapper.selectCount(new LambdaQueryWrapper<PluginToolEntity>()
                .eq(PluginToolEntity::getPluginId, plugin.getId())
                .eq(PluginToolEntity::getCode, request.getCode()));
        if (count > 0) throw new BusinessException(ErrorCode.DUPLICATE_SUBMIT, "该插件下工具 code 已存在");

        PluginToolEntity tool = new PluginToolEntity();
        tool.setPluginId(plugin.getId());
        tool.setName(request.getName());
        tool.setCode(request.getCode());
        tool.setDescription(request.getDescription());
        tool.setParameters(request.getParameters());
        tool.setOutputSchema(request.getOutputSchema());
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
        try {
            tool = toolMapper.selectOne(new LambdaQueryWrapper<PluginToolEntity>()
                    .eq(PluginToolEntity::getPluginId, Long.valueOf(pluginId))
                    .eq(PluginToolEntity::getId, Long.valueOf(toolId))
                    .eq(PluginToolEntity::getStatus, "active")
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