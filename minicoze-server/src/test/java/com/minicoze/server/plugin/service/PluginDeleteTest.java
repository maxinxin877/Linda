package com.minicoze.server.plugin.service;

import com.minicoze.server.plugin.support.PluginRateLimiter;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;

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
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.minicoze.server.agent.mapper.AgentMapper;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.modelmanagement.service.ApiKeyCryptoService;
import com.minicoze.server.plugin.dto.CreatePluginRequestDTO;
import com.minicoze.server.plugin.entity.PluginEntity;
import com.minicoze.server.plugin.entity.PluginToolEntity;
import com.minicoze.server.plugin.mapper.PluginInvocationMapper;
import com.minicoze.server.plugin.mapper.PluginMapper;
import com.minicoze.server.plugin.mapper.PluginToolMapper;
import com.minicoze.server.plugin.service.impl.PluginServiceImpl;

/**
 * 插件删除与类型标注的行为锁。
 *
 * 锁住三条容易在「顺手简化」中被弄丢的规则：
 * ① 内置插件（V1.5.x 种子脚本维护）任何账号都删不掉；
 * ② 还被 Agent 绑定时先拒绝，让用户去解绑，而不是静默改变别人 Agent 的能力；
 * ③ 删除必须连带软删工具行 —— 工具是按全局 tool.code 反查的，
 *    只标 plugin 那一行的话工具照样能被调用、照样写流水。
 *
 * 同时锁住 createPlugin 写 'custom'：改回 'builtin' 会让用户自建的插件
 * 在页面上显示成「内置插件」，并且永远拿不到删除入口。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class PluginDeleteTest {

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

    private PluginServiceImpl service;

    /**
     * deletePlugin 走 LambdaUpdateWrapper，列名由 MyBatis-Plus 的 lambda 缓存解析。
     * 纯 Mockito 环境没有 SqlSessionFactory，缓存是空的，不初始化就会在 .set() 上抛
     * 「can not find lambda cache for this entity」。写法与 ChunkConfigPersistenceTest 一致。
     */
    @BeforeAll
    static void initTableInfo() {
        if (TableInfoHelper.getTableInfo(PluginEntity.class) == null) {
            MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
            assistant.setCurrentNamespace(PluginDeleteTest.class.getName());
            TableInfoHelper.initTableInfo(assistant, PluginEntity.class);
        }
        if (TableInfoHelper.getTableInfo(PluginToolEntity.class) == null) {
            MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
            assistant.setCurrentNamespace(PluginDeleteTest.class.getName() + "#tool");
            TableInfoHelper.initTableInfo(assistant, PluginToolEntity.class);
        }
    }

    @BeforeEach
    void setUp() {
        service = new PluginServiceImpl(pluginMapper, toolMapper, invocationMapper, agentMapper,
                new ObjectMapper(), new PluginRateLimiter(true, 60, 60000),
                apiKeyCryptoService);
    }

    private PluginEntity plugin(long id, String code, String type, String status, LocalDateTime deletedAt) {
        PluginEntity p = new PluginEntity();
        p.setId(id);
        p.setCode(code);
        p.setType(type);
        p.setStatus(status);
        p.setDeletedAt(deletedAt);
        return p;
    }

    @Test
    @DisplayName("🔴 内置插件拒删：40300，且 plugin / plugin_tool 一行都不许写")
    void rejectsBuiltinPlugin() {
        when(pluginMapper.selectById(1001L)).thenReturn(plugin(1001L, "weather", "builtin", "active", null));

        BusinessException ex = assertThrows(BusinessException.class, () -> service.deletePlugin("1001"));

        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN);
        assertThat(ex.getMessage()).contains("内置插件");
        verify(pluginMapper, never()).update(isNull(), any());
        verify(toolMapper, never()).update(isNull(), any());
    }

    @Test
    @DisplayName("🔴 仍被 Agent 绑定拒删：44009，并把绑定条数写进文案")
    void rejectsPluginStillBoundToAgents() {
        when(pluginMapper.selectById(3000L))
                .thenReturn(plugin(3000L, "my_helper", "custom", "active", null));
        when(pluginMapper.countAliveAgentBindings(3000L)).thenReturn(2L);

        BusinessException ex = assertThrows(BusinessException.class, () -> service.deletePlugin("3000"));

        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.RESOURCE_IN_USE);
        assertThat(ex.getMessage()).contains("2");
        verify(pluginMapper, never()).update(isNull(), any());
        verify(toolMapper, never()).update(isNull(), any());
    }

    @Test
    @DisplayName("自建插件：先软删工具再软删插件，两条 update 都必须发出")
    void softDeletesPluginAndItsTools() {
        when(pluginMapper.selectById(3000L))
                .thenReturn(plugin(3000L, "my_helper", "custom", "active", null));
        when(pluginMapper.countAliveAgentBindings(3000L)).thenReturn(0L);
        when(toolMapper.update(isNull(), any())).thenReturn(3);

        service.deletePlugin("3000");

        verify(toolMapper).update(isNull(), any());
        verify(pluginMapper).update(isNull(), any());
    }

    @Test
    @DisplayName("已停用（disabled）的自建插件仍然能删，「停用」不能变成单向门")
    void allowsDeleteOfDisabledCustomPlugin() {
        when(pluginMapper.selectById(3000L))
                .thenReturn(plugin(3000L, "my_helper", "custom", "disabled", null));
        when(pluginMapper.countAliveAgentBindings(3000L)).thenReturn(0L);

        service.deletePlugin("3000");

        verify(pluginMapper).update(isNull(), any());
    }

    @Test
    @DisplayName("已经删过的再删一次按不存在处理（40400），不做第二次软删")
    void rejectsAlreadyDeletedPlugin() {
        when(pluginMapper.selectById(3000L)).thenReturn(
                plugin(3000L, "my_helper", "custom", "active", LocalDateTime.now()));

        BusinessException ex = assertThrows(BusinessException.class, () -> service.deletePlugin("3000"));

        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND);
        verify(pluginMapper, never()).update(isNull(), any());
    }

    @Test
    @DisplayName("id 非法 → 40000，不落到 selectById")
    void rejectsNonNumericId() {
        BusinessException ex = assertThrows(BusinessException.class, () -> service.deletePlugin("abc"));

        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.PARAM_INVALID);
        verify(pluginMapper, never()).selectById(anyLong());
    }

    @Test
    @DisplayName("🔴 用户新建的插件必须标 custom：标成 builtin 就显示成「内置插件」且没有删除入口")
    void createPluginIsTypedCustom() {
        when(pluginMapper.selectCount(any())).thenReturn(0L);

        CreatePluginRequestDTO request = new CreatePluginRequestDTO();
        request.setName("我的插件");
        request.setCode("my_helper");

        service.createPlugin(request);

        ArgumentCaptor<PluginEntity> captor = ArgumentCaptor.forClass(PluginEntity.class);
        verify(pluginMapper).insert(captor.capture());
        assertThat(captor.getValue().getType()).isEqualTo("custom");
    }
}
