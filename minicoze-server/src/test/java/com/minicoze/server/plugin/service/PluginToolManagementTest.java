package com.minicoze.server.plugin.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.List;

import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.agent.mapper.AgentMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.modelmanagement.service.ApiKeyCryptoService;
import com.minicoze.server.plugin.dto.UpdatePluginRequestDTO;
import com.minicoze.server.plugin.dto.UpdatePluginToolRequestDTO;
import com.minicoze.server.plugin.entity.PluginEntity;
import com.minicoze.server.plugin.support.PluginRateLimiter;
import com.minicoze.server.plugin.entity.PluginToolEntity;
import com.minicoze.server.plugin.mapper.PluginInvocationMapper;
import com.minicoze.server.plugin.mapper.PluginMapper;
import com.minicoze.server.plugin.mapper.PluginToolMapper;
import com.minicoze.server.plugin.service.impl.PluginServiceImpl;

/**
 * 插件 / 工具的编辑与删除行为锁。
 *
 * 锁住三条最容易在"补个 CRUD"时被写错的规则：
 * 1. 内置插件与内置工具不可改不可删 —— 它们是平台已承诺的能力；
 * 2. 编辑 HTTP 工具时，请求头填空等于保留原密钥 —— 详情接口回显的是掩码，
 *    若把空串当新值落库，用户"只改个超时"就会把自己的 API Key 清空；
 * 3. 停用插件不能走 getPluginDetail —— 那个方法把 disabled 当"不存在"，
 *    停用成功却回 404，前端会以为操作失败。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PluginToolManagementTest {

    @Mock
    private PluginMapper pluginMapper;

    @Mock
    private PluginToolMapper toolMapper;

    @Mock
    private PluginInvocationMapper invocationMapper;

    @Mock
    private AgentMapper agentMapper;

    @Mock
    private ApiKeyCryptoService apiKeyCryptoService;

    private final ObjectMapper objectMapper = new ObjectMapper();

    private PluginServiceImpl service;

    @BeforeAll
    static void initTableInfo() {
        if (TableInfoHelper.getTableInfo(PluginEntity.class) == null) {
            MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
            assistant.setCurrentNamespace(PluginToolManagementTest.class.getName());
            TableInfoHelper.initTableInfo(assistant, PluginEntity.class);
        }
        if (TableInfoHelper.getTableInfo(PluginToolEntity.class) == null) {
            MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
            assistant.setCurrentNamespace(PluginToolManagementTest.class.getName() + "#tool");
            TableInfoHelper.initTableInfo(assistant, PluginToolEntity.class);
        }
    }

    @BeforeEach
    void setUp() {
        service = new PluginServiceImpl(pluginMapper, toolMapper, invocationMapper, agentMapper,
                objectMapper, new PluginRateLimiter(true, 60, 60000),
                apiKeyCryptoService);
        // 加密/解密用可逆的伪实现，便于断言"落库前拿到的是明文还是空串"
        when(apiKeyCryptoService.encrypt(anyString())).thenAnswer(invocation -> {
            String plain = invocation.getArgument(0);
            return new ApiKeyCryptoService.EncryptedApiKey("cipher-" + plain, "iv-1", "", "");
        });
        when(apiKeyCryptoService.decrypt("cipher-secret", "iv-1")).thenReturn("secret-key");
    }

    private PluginEntity plugin(long id, String code, String type, String status) {
        PluginEntity entity = new PluginEntity();
        entity.setId(id);
        entity.setCode(code);
        entity.setName("插件");
        entity.setType(type);
        entity.setStatus(status);
        return entity;
    }

    private PluginToolEntity tool(long id, long pluginId, String code, String type, String status) {
        PluginToolEntity entity = new PluginToolEntity();
        entity.setId(id);
        entity.setPluginId(pluginId);
        entity.setCode(code);
        entity.setName("工具");
        entity.setDescription("描述");
        entity.setParameters(objectMapper.createObjectNode());
        entity.setType(type);
        entity.setStatus(status);
        return entity;
    }

    @Test
    @DisplayName("内置工具不可删除：40300，且不写库")
    void rejectsDeletingBuiltinTool() {
        when(pluginMapper.selectById(3000L)).thenReturn(plugin(3000L, "weather", "builtin", "active"));
        when(toolMapper.selectOne(any())).thenReturn(tool(4000L, 3000L, "get_weather", "builtin", "active"));
        when(toolMapper.selectList(any())).thenReturn(List.of());

        assertThatThrownBy(() -> service.deleteTool("3000", "4000"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(ErrorCode.FORBIDDEN.getCode()));

        verify(toolMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("存量行的 type 为 NULL 时，仍按 code 白名单认出内置工具")
    void treatsNullTypeBuiltinByCode() {
        when(pluginMapper.selectById(3000L)).thenReturn(plugin(3000L, "weather", "builtin", "active"));
        // V2.10.0 之前创建的行没有 type 列值
        when(toolMapper.selectOne(any())).thenReturn(tool(4000L, 3000L, "get_weather", null, "active"));
        when(toolMapper.selectList(any())).thenReturn(List.of());

        assertThatThrownBy(() -> service.deleteTool("3000", "4000"))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(ErrorCode.FORBIDDEN.getCode()));
    }

    @Test
    @DisplayName("自建工具可以删除，且只软删这一行")
    void deletesCustomTool() {
        when(pluginMapper.selectById(3000L)).thenReturn(plugin(3000L, "my_helper", "custom", "active"));
        when(toolMapper.selectOne(any())).thenReturn(tool(4001L, 3000L, "query_order", "http", "active"));
        when(toolMapper.selectList(any())).thenReturn(List.of());

        service.deleteTool("3000", "4001");

        // 删除走的是 update(...) 写 deleted_at，而不是 deleteById 物理删
        verify(toolMapper).update(any(), any());
    }

    @Test
    @DisplayName("内置插件不可改名：40300")
    void rejectsRenamingBuiltinPlugin() {
        when(pluginMapper.selectById(3000L)).thenReturn(plugin(3000L, "weather", "builtin", "active"));

        UpdatePluginRequestDTO request = new UpdatePluginRequestDTO();
        request.setName("改个名");

        assertThatThrownBy(() -> service.updatePlugin("3000", request))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(ErrorCode.FORBIDDEN.getCode()));

        verify(pluginMapper, never()).update(any(), any());
    }

    @Test
    @DisplayName("🔴 编辑 HTTP 工具时请求头留空，必须沿用原密钥而不是写成空串")
    void keepsOriginalHeaderWhenBlankOnEdit() {
        PluginEntity plugin = plugin(3000L, "my_helper", "custom", "active");
        when(pluginMapper.selectById(3000L)).thenReturn(plugin);

        PluginToolEntity existing = tool(4001L, 3000L, "query_order", "http", "active");
        existing.setHttpConfig(objectMapper.valueToTree(java.util.Map.of(
                "url", "https://api.example.com/orders",
                "method", "GET",
                "headers", java.util.Map.of("X-Api-Key", java.util.Map.of(
                        "cipher", "cipher-secret", "iv", "iv-1")))));
        when(toolMapper.selectOne(any())).thenReturn(existing);
        when(toolMapper.selectList(any())).thenReturn(List.of());

        UpdatePluginToolRequestDTO request = new UpdatePluginToolRequestDTO();
        request.setName("查询订单");
        request.setDescription("按订单号查询");
        request.setParameters(objectMapper.createObjectNode());
        request.setHttpConfig(objectMapper.valueToTree(java.util.Map.of(
                "url", "https://api.example.com/orders",
                "method", "GET",
                "timeoutMs", 5000,
                // 用户没改请求头，前端提交上来的是空串
                "headers", java.util.Map.of("X-Api-Key", ""))));

        service.updateTool("3000", "4001", request);

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(apiKeyCryptoService, org.mockito.Mockito.atLeastOnce()).encrypt(captor.capture());
        assertThat(captor.getAllValues())
                .as("空串必须被替换成库里原有的明文，否则用户会丢密钥")
                .contains("secret-key")
                .doesNotContain("");
    }

    @Test
    @DisplayName("编辑 HTTP 工具时会重新校验地址，内网地址仍被拒绝")
    void revalidatesUrlOnEdit() {
        when(pluginMapper.selectById(3000L)).thenReturn(plugin(3000L, "my_helper", "custom", "active"));
        PluginToolEntity existing = tool(4001L, 3000L, "query_order", "http", "active");
        existing.setHttpConfig(objectMapper.valueToTree(java.util.Map.of(
                "url", "https://api.example.com/orders", "method", "GET")));
        when(toolMapper.selectOne(any())).thenReturn(existing);

        UpdatePluginToolRequestDTO request = new UpdatePluginToolRequestDTO();
        request.setName("查询订单");
        request.setDescription("按订单号查询");
        request.setParameters(objectMapper.createObjectNode());
        request.setHttpConfig(objectMapper.valueToTree(java.util.Map.of(
                "url", "http://169.254.169.254/latest/meta-data", "method", "GET")));

        assertThatThrownBy(() -> service.updateTool("3000", "4001", request))
                .isInstanceOf(BusinessException.class)
                .satisfies(ex -> assertThat(((BusinessException) ex).getCode())
                        .isEqualTo(ErrorCode.PARAM_INVALID.getCode()));
    }

    @Test
    @DisplayName("🔴 停用插件要返回详情而不是 404：getPluginDetail 会把 disabled 当不存在")
    void disablingPluginStillReturnsDetail() {
        PluginEntity plugin = plugin(3000L, "my_helper", "custom", "active");
        plugin.setDescription("描述");
        plugin.setCreatedAt(LocalDateTime.now());
        when(pluginMapper.selectById(3000L)).thenReturn(plugin);
        when(toolMapper.selectList(any())).thenReturn(List.of());

        var detail = service.updatePluginStatus("3000", "disabled");

        assertThat(detail).isNotNull();
        assertThat(detail.status()).isEqualTo("disabled");
    }

    @Test
    @DisplayName("🔴 停用后的工具仍能再启用：查工具不能把 status=active 当查找条件")
    void disabledToolCanStillBeEdited() {
        PluginEntity plugin = plugin(3000L, "my_helper", "custom", "active");
        plugin.setDescription("描述");
        when(pluginMapper.selectById(3000L)).thenReturn(plugin);

        PluginToolEntity tool = new PluginToolEntity();
        tool.setId(7001L);
        tool.setPluginId(3000L);
        tool.setCode("web_search");
        tool.setName("联网搜索");
        tool.setDescription("描述");
        tool.setType("builtin");
        tool.setStatus("disabled");
        when(toolMapper.selectOne(any())).thenReturn(tool);
        when(toolMapper.update(any(), any())).thenReturn(1);
        when(toolMapper.selectList(any())).thenReturn(List.of(tool));

        service.updateToolStatus("3000", "7001", "active");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Wrapper<PluginToolEntity>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(toolMapper).selectOne(captor.capture());
        // mock 不真的执行 SQL，所以断言只能落在 wrapper 上 —— 这正是这条用例的价值：
        // 一旦有人把 eq(status,"active") 加回查找条件，停用就重新变成单向门
        // （编辑 / 再启用 / 删除全部 404），这里会立刻红，且不需要真连库。
        assertThat(captor.getValue().getSqlSegment()).doesNotContain("status");

        // 对照组：同一次调用里负责写状态的 UPDATE 必然含 status。
        // 没有这条，上面那条否定断言可能只是因为「SQL 片段根本没取到」而假绿。
        // 注意 UPDATE 的赋值在 getSqlSet() 里，getSqlSegment() 只给 WHERE，
        // 所以这里要按 LambdaUpdateWrapper 取。
        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaUpdateWrapper<PluginToolEntity>> updateCaptor =
                ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(toolMapper).update(org.mockito.ArgumentMatchers.isNull(), updateCaptor.capture());
        assertThat(updateCaptor.getValue().getSqlSet()).contains("status");
    }
}
