package com.minicoze.server.conversation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.minicoze.server.conversation.entity.AgentTraceEntity;
import com.minicoze.server.conversation.mapper.AgentTraceMapper;
import com.minicoze.server.conversation.service.impl.AgentTraceQueryServiceImpl;
import com.minicoze.server.conversation.vo.AgentTracePrincipalVO;
import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import org.apache.ibatis.annotations.Select;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/**
 * 方案 A 身份反查的行为测试（{@link AgentTraceQueryService#resolveByTraceId}）。
 *
 * <p><b>为什么是纯 Mockito 单测而不是 {@code @SpringBootTest}</b>：
 * 本类的 Mapper 已被 mock，压根不需要数据库；而 {@code @SpringBootTest} 会触发
 * Flyway + Hikari 连接，用开发机上的容器凭据（PG 密码因人而异）跑测试必然在
 * CI 上挂掉——曾经就因为 {@code application.yml} 默认写的 {@code minicoze/minicoze}
 * 与本机真实凭据 {@code postgres/postgres} 不一致，导致 8 个用例全部
 * 报 "Failed to load ApplicationContext"。<b>让测试不依赖外部状态，是这里的第一优先级。</b>
 * 代价是测不到 Spring 装配；装配问题应由一个独立的最小上下文冒烟测试覆盖。
 *
 * <p><b>为什么这些用例值得存在</b>：本方法是「Python 用 traceId 换用户身份」的唯一入口。
 * 一旦被改松（加了模糊匹配、缓存了上次结果、查不到时返回兜底身份），
 * 越权面就静默打开，而功能测试<b>照样全绿</b>。所以这里逐条钉死失败分支。
 */
@DisplayName("方案 A：traceId → agent_trace → user_id 身份反查")
class AgentTraceQueryServiceTest {

    private static final String TRACE_OK = "aaaabbbbccccddddeeeeffff00001111";
    private static final String TRACE_ABORTED = "11112222333344445555666677778888";
    private static final String TRACE_ABSENT = "99998888777766665555444433332222";

    private final AgentTraceMapper mapper = Mockito.mock(AgentTraceMapper.class);
    private final AgentTraceQueryService service = new AgentTraceQueryServiceImpl(mapper);

    @Test
    @DisplayName("命中 SUCCEEDED → 返回数据库里的 userId 与 conversationId")
    void resolve_returnsIdentityFromDatabase() {
        given(TRACE_OK, 90001L, 1001L, "SUCCEEDED");

        AgentTracePrincipalVO principal = service.resolveByTraceId(TRACE_OK);

        assertThat(principal.userId()).isEqualTo(90001L);
        assertThat(principal.conversationId()).isEqualTo(1001L);
        assertThat(principal.status()).isEqualTo("SUCCEEDED");
        assertThat(principal.isAborted()).isFalse();
    }

    @Test
    @DisplayName("🔴 userId 必须来自 DB，Python 传入的任何值都不参与")
    void resolve_ignoresAnyUserIdFromCaller() throws NoSuchMethodException {
        // 本方法的签名里根本没有 userId 参数 —— 这就是「Python 无法影响身份」的物理保证。
        // 用反射钉死它：将来若有人「顺手」加个 userId 入参，这条测试立刻红。
        assertThat(AgentTraceQueryService.class
                .getMethod("resolveByTraceId", String.class)
                .getParameterCount())
                .as("resolveByTraceId 只能收 traceId 一个参数，收下 userId 即等于把鉴权交给调用方")
                .isEqualTo(1);
    }

    @Test
    @DisplayName("status=ABORTED → 40900 拒绝，不返回身份")
    void resolve_rejectsAbortedRun() {
        given(TRACE_ABORTED, 90002L, 1002L, "ABORTED");

        assertThatThrownBy(() -> service.resolveByTraceId(TRACE_ABORTED))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.CONVERSATION_DELETED.getCode());
    }

    @Test
    @DisplayName("查不到行 → 40001，绝不返回兜底身份")
    void resolve_rejectsUnknownTraceId() {
        when(mapper.selectIdentityByTraceId(TRACE_ABSENT)).thenReturn(null);

        assertThatThrownBy(() -> service.resolveByTraceId(TRACE_ABSENT))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.PARAM_INVALID.getCode());
    }

    @Test
    @DisplayName("🔴 traceId 缺失时必须拒绝，绝不能像请求入口那样兜底生成")
    void resolve_rejectsNullInsteadOfGenerating() {
        // TraceIdFilter 在入口缺失时会兜底生成（合理，那是给日志用的）；
        // 但反查阶段缺失就是缺失 —— 凭空造一个 traceId 去查，必然查不到，
        // 还会在日志里留下误导记录。两条路径的差异是本测试的核心。
        assertThatThrownBy(() -> service.resolveByTraceId(null))
                .isInstanceOf(BusinessException.class)
                .extracting(ex -> ((BusinessException) ex).getCode())
                .isEqualTo(ErrorCode.PARAM_INVALID.getCode());

        verify(mapper, never()).selectIdentityByTraceId(anyString());
    }

    @Test
    @DisplayName("格式非法的 traceId 在落库前就被拒（大小写 / 长度 / 非 hex）")
    void resolve_rejectsMalformedTraceIdBeforeQuery() {
        String[] malformed = {
                "AAAABBBBCCCCDDDDEEEEFFFF00001111",       // 大写（曾有上游这么发）
                "aaaabbbbccccddddeeeeffff0000111",        // 31 位
                "aaaabbbbccccddddeeeeffff000011112",      // 33 位
                "aaaabbbbccccddddeeeeffff0000111g",       // 含非 hex 字符
                "   ",                                    // 纯空白
        };

        for (String raw : malformed) {
            assertThatThrownBy(() -> service.resolveByTraceId(raw))
                    .as("非法 traceId 应被拒：%s", raw)
                    .isInstanceOf(BusinessException.class);
        }

        // 关键断言：一个都没落到 Mapper —— 格式校验必须在最前面，省掉一次无谓查询
        verify(mapper, never()).selectIdentityByTraceId(anyString());
    }

    @Test
    @DisplayName("前后空白可容错（HTTP 头被某些代理裁剪后常见），trim 后仍能命中")
    void resolve_trimsSurroundingWhitespace() {
        given(TRACE_OK, 90001L, 1001L, "SUCCEEDED");

        assertThat(service.resolveByTraceId("  " + TRACE_OK + "  ").userId()).isEqualTo(90001L);
    }

    @Test
    @DisplayName("🔴 主键查询不得附加任何条件（不加 user_id / 不加 deleted_at）")
    void resolve_usesBarePrimaryKeyLookup() throws NoSuchMethodException {
        Select select = AgentTraceMapper.class
                .getMethod("selectIdentityByTraceId", String.class)
                .getAnnotation(Select.class);
        assertThat(select).as("必须用注解写 SQL（团队禁止 MyBatis XML）").isNotNull();

        String sql = String.join(" ", select.value());
        assertThat(sql).doesNotContain("deleted_at");
        // user_id 只能出现在 SELECT 列里，绝不能出现在 WHERE 里：
        // 反查的目的就是查回 user_id，加了等值条件会永远查不到行
        assertThat(sql).doesNotContain("user_id =");
        assertThat(sql).doesNotContain("user_id=");
        assertThat(sql).contains("user_id");
    }

    private void given(String traceId, Long userId, Long conversationId, String status) {
        AgentTraceEntity entity = new AgentTraceEntity();
        entity.setTraceId(traceId);
        entity.setUserId(userId);
        entity.setConversationId(conversationId);
        entity.setStatus(status);
        when(mapper.selectIdentityByTraceId(traceId)).thenReturn(entity);
    }
}
