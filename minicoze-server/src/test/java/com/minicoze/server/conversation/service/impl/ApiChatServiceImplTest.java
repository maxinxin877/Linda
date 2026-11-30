package com.minicoze.server.conversation.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DuplicateKeyException;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.constant.TraceStatus;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.model.AgentRuntimeContext;
import com.minicoze.server.common.model.agent.AgentInfo;
import com.minicoze.server.conversation.dto.ApiChatMessageDTO;
import com.minicoze.server.conversation.dto.ApiChatRequestDTO;
import com.minicoze.server.conversation.entity.AgentTraceEntity;
import com.minicoze.server.conversation.service.AgentConfigService;
import com.minicoze.server.conversation.service.AgentInfoProvider;
import com.minicoze.server.conversation.service.AgentRunSummary;
import com.minicoze.server.conversation.service.ApiChatPrepare;
import com.minicoze.server.conversation.service.TraceService;

/**
 * {@link ApiChatServiceImpl} 测试。
 *
 * 重点防三类事故：
 * - 越权：拿到一个 api_key 就能跑别人名下的 Agent。
 *   归属校验写错方向（{@code userId.equals(createdBy)} 写成反向没问题，
 *   但判 null 时选错「放行/拒绝」就是事故）；
 * - system 消息重复：外部 system 进了 messages → 模型收到两条 system → 端点 400；
 *    落库越界：外部链路意外写了 conversation / message，把调用方的
 *   用户前端灌满空会话。
 */
@ExtendWith(MockitoExtension.class)
class ApiChatServiceImplTest {

    @Mock
    private TraceService traceService;
    @Mock
    private AgentConfigService agentConfigService;
    @Mock
    private org.springframework.beans.factory.ObjectProvider<AgentInfoProvider> agentInfoProvider;
    @Mock
    private AgentInfoProvider infoProvider;

    @InjectMocks
    private ApiChatServiceImpl service;

    private static final String TRACE_ID = "a".repeat(32);
    private static final Long AGENT_ID = 100L;
    private static final Long OWNER_ID = 200L;

    /** 一个归属 OWNER_ID 的 Agent 配置 */
    private AgentInfo infoWithOwner(Long createdBy) {
        return new AgentInfo(7L, "你是客服助手", 3L, "deepseek", "deepseek-chat",
                0.7, 0.9, 8192, 10,
                List.of(), List.of(), List.of(), createdBy);
    }

    private ApiChatRequestDTO req(ApiChatMessageDTO... messages) {
        return new ApiChatRequestDTO(AGENT_ID, List.of(messages));
    }

    private ApiChatMessageDTO msg(String role, String content) {
        return new ApiChatMessageDTO(role, content);
    }

    private void stubAgent(AgentInfo info) {
        when(agentInfoProvider.getIfAvailable()).thenReturn(infoProvider);
        // 三参版本：外部 API 会带 publishedVersionId（评测要固定版本），
    // 只桩两参会让 Mockito 走默认方法委托，参数对不上 -> PotentialStubbingProblem
    when(infoProvider.find(anyLong(), anyBoolean(), nullable(Long.class))).thenReturn(info);
        AgentRuntimeContext.AgentConfig config = new AgentRuntimeContext.AgentConfig(
                AGENT_ID, 7L, 3L, "deepseek-chat", "https://x", "sk-x",
                "", 0.7, 0.9, 8192, "deepseek", Map.of(), null);
        when(agentConfigService.buildForTrace(any(), any())).thenReturn(config);
        // 必须桩：trimHistory 无条件调用它，Mockito 对 int 的默认返回值是 0，
        //    而 0 的语义是「明确不带历史」→ 不桩会让所有历史用例凭空清空
        when(agentConfigService.historyTurns(any())).thenReturn(10);
    }

    /**
     * 只桩「查 Agent」，不桩 build。
     *
     * 🐛 MockitoExtension 默认 STRICT_STUBS：未被调用的桩会判为
     * UnnecessaryStubbing 并让用例失败。越权校验在 build 之前就抛了异常，
     * 此时桩 build 反而报错——所以拆成两个方法，各取所需。
     */
    private void stubAgentLookupOnly(AgentInfo info) {
        when(agentInfoProvider.getIfAvailable()).thenReturn(infoProvider);
        // 三参版本：外部 API 会带 publishedVersionId（评测要固定版本），
    // 只桩两参会让 Mockito 走默认方法委托，参数对不上 -> PotentialStubbingProblem
    when(infoProvider.find(anyLong(), anyBoolean(), nullable(Long.class))).thenReturn(info);
    }

    // ---- 越权校验 ----

    @Test
    @DisplayName("越权：Agent 不属于该用户 → 40300（否则拿到 api_key 就能跑别人的 Agent）")
    void rejectsAgentOwnedByAnotherUser() {
        stubAgentLookupOnly(infoWithOwner(OWNER_ID));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.begin(req(msg("user", "你好")), TRACE_ID, 999L));

        assertEquals(ErrorCode.FORBIDDEN.getCode(), ex.getCode());
        // 校验不过必须一行都不写：写了 trace 就等于在别人名下留了条流水
        verify(traceService, never()).initRunning(any());
    }

    @Test
    @DisplayName("归属一致 → 正常放行")
    void acceptsAgentOwnedByCaller() {
        stubAgent(infoWithOwner(OWNER_ID));

        ApiChatPrepare prep = service.begin(req(msg("user", "你好")), TRACE_ID, OWNER_ID);

        assertEquals(OWNER_ID, prep.userId());
        verify(traceService).initRunning(any());
    }

    @Test
    @DisplayName("createdBy 为 null → 放行而非拒绝（本地 dev 通道无 Agent 表，不能因此全盘不可用）")
    void nullCreatedByIsAllowed() {
        stubAgent(infoWithOwner(null));

        ApiChatPrepare prep = service.begin(req(msg("user", "你好")), TRACE_ID, 999L);

        assertEquals(999L, prep.userId());
        verify(traceService).initRunning(any());
    }

    @Test
    @DisplayName("强制正式版本：find 的第二参必须硬编码 false，不受任何入参影响")
    void alwaysRequestsPublishedVersion() {
        stubAgent(infoWithOwner(OWNER_ID));

        service.begin(req(msg("user", "你好")), TRACE_ID, OWNER_ID);

        // 草稿版本可能是半成品，让外部流量打上去等于把未完成的产品暴露给客户
        // 外部 API 现在会把 publishedVersionId 一起传下来（null 表示不固定版本），
    // 断言仍是「不接受草稿」这一条语义
    verify(infoProvider).find(eq(AGENT_ID), eq(false), isNull());
    }

    // ---- 落库范围 ----

    @Test
    @DisplayName("只落 agent_trace：conversation_id 恒 null、trace_source 恒 SDK_API")
    void persistsOnlyTraceWithNullConversation() {
        stubAgent(infoWithOwner(OWNER_ID));

        service.begin(req(msg("user", "你好")), TRACE_ID, OWNER_ID);

        ArgumentCaptor<AgentTraceEntity> captor = ArgumentCaptor.forClass(AgentTraceEntity.class);
        verify(traceService).initRunning(captor.capture());
        AgentTraceEntity trace = captor.getValue();

        assertNull(trace.getConversationId(),
                "外部链路无会话，conversation_id 必须为 null（V1.4.2 已改列可空）");
        assertEquals("SDK_API", trace.getTraceSource(),
                "trace_source 必须是 SDK_API，否则用量统计会把外部调用算进 WEB_UI");
        assertEquals(TraceStatus.RUNNING, trace.getStatus());
        assertEquals(AGENT_ID, trace.getAgentId());
        assertEquals(OWNER_ID, trace.getUserId());
        assertEquals(TRACE_ID, trace.getTraceId());
        assertEquals("你好", trace.getInputText());
    }

    @Test
    @DisplayName("撞 traceId 主键 → 40901（trace_id 即幂等键）")
    void duplicateTraceIdBecomesDuplicateSubmit() {
        stubAgent(infoWithOwner(OWNER_ID));
        // initRunning 返回 void，必须用 doThrow 而不是 when(...).thenThrow(...)
        // ——后者在 void 方法上编译不过（此处不允许使用"空"类型）
        org.mockito.Mockito.doThrow(new DuplicateKeyException("duplicate key"))
                .when(traceService).initRunning(any());

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.begin(req(msg("user", "你好")), TRACE_ID, OWNER_ID));

        assertEquals(ErrorCode.DUPLICATE_SUBMIT.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("input_text 超长截断到 4000 字")
    void inputTextIsTruncated() {
        stubAgent(infoWithOwner(OWNER_ID));
        String longText = "问".repeat(5000);

        service.begin(req(msg("user", longText)), TRACE_ID, OWNER_ID);

        ArgumentCaptor<AgentTraceEntity> captor = ArgumentCaptor.forClass(AgentTraceEntity.class);
        verify(traceService).initRunning(captor.capture());
        assertEquals(4000, captor.getValue().getInputText().length());
    }

    // ---- system 合并 ----

    @Test
    @DisplayName("system 不进 messages，合并进 systemPrompt（否则模型收到两条 system → 400）")
    void systemMessageIsMergedIntoSystemPrompt() {
        stubAgent(infoWithOwner(OWNER_ID));

        ApiChatPrepare prep = service.begin(
                req(msg("system", "回答要简短"), msg("user", "你好")), TRACE_ID, OWNER_ID);

        assertEquals("你是客服助手\n\n回答要简短", prep.agentInfo().systemPrompt(),
                "Agent 配置在前、调用方附加在后");

        // messages 里绝不能出现 SYSTEM —— Python 已按 systemPrompt 生成过一条
        for (AgentRuntimeContext.AgentMessage m : prep.history()) {
            assertTrue(!"SYSTEM".equals(m.role()),
                    "system 消息漏进了 messages，模型会收到两条 system");
        }
    }

    @Test
    @DisplayName("多条 system 按顺序拼接（丢掉任何一条都会让调用方的约束凭空消失）")
    void multipleSystemMessagesAreConcatenated() {
        stubAgent(infoWithOwner(OWNER_ID));

        ApiChatPrepare prep = service.begin(
                req(msg("system", "约束一"), msg("system", "约束二"), msg("user", "你好")),
                TRACE_ID, OWNER_ID);

        assertEquals("你是客服助手\n\n约束一\n\n约束二", prep.agentInfo().systemPrompt());
    }

    @Test
    @DisplayName("无 system 时 systemPrompt 保持 Agent 原配置")
    void noSystemKeepsOriginalPrompt() {
        stubAgent(infoWithOwner(OWNER_ID));

        ApiChatPrepare prep = service.begin(req(msg("user", "你好")), TRACE_ID, OWNER_ID);

        assertEquals("你是客服助手", prep.agentInfo().systemPrompt());
    }

    @Test
    @DisplayName("合并不能就地改原对象：两次调用各自拼接，不累积")
    void mergeDoesNotMutateOriginalInfo() {
        AgentInfo shared = infoWithOwner(OWNER_ID);
        stubAgent(shared);

        service.begin(req(msg("system", "第一次"), msg("user", "q1")), TRACE_ID, OWNER_ID);
        service.begin(req(msg("user", "q2")), "b".repeat(32), OWNER_ID);

        // 原 AgentInfo 必须还是原始值，否则第二次调用会带上前一次的 system
        assertEquals("你是客服助手", shared.systemPrompt());
    }

    // ---- messages 归一化 ----

    @Test
    @DisplayName("历史消息 role 转大写，本轮输入不进 history（buildContext 会自己追加）")
    void historyIsNormalizedAndExcludesCurrentInput() {
        stubAgent(infoWithOwner(OWNER_ID));

        ApiChatPrepare prep = service.begin(
                req(msg("user", "第一问"), msg("assistant", "第一答"), msg("user", "第二问")),
                TRACE_ID, OWNER_ID);

        assertEquals(2, prep.history().size(), "history 应只有前两条");
        assertEquals("USER", prep.history().get(0).role());
        assertEquals("第一问", prep.history().get(0).content());
        assertEquals("ASSISTANT", prep.history().get(1).role());
        assertEquals("第二问", prep.inputText(), "本轮输入单独取出");
    }

    @Test
    @DisplayName("role 大小写不敏感（Python 侧会统一转小写）")
    void roleIsCaseInsensitive() {
        stubAgent(infoWithOwner(OWNER_ID));

        ApiChatPrepare prep = service.begin(
                req(msg("User", "第一问"), msg("USER", "第二问")), TRACE_ID, OWNER_ID);

        assertEquals(1, prep.history().size());
        assertEquals("USER", prep.history().get(0).role());
    }

    @Test
    @DisplayName("没有 user 消息 → 40000（否则 input_text 为空，链路无从回查）")
    void rejectsWhenNoUserMessage() {
        // 不打任何桩：消息归一化在查 Agent 之前，桩了也只会触发
        //    Mockito 的 UnnecessaryStubbingException —— 那反倒证明「没查库就先拒了」
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.begin(req(msg("assistant", "我先说话")), TRACE_ID, OWNER_ID));

        assertEquals(ErrorCode.PARAM_INVALID.getCode(), ex.getCode());
        verify(traceService, never()).initRunning(any());
    }

    @Test
    @DisplayName("本轮输入（最后一条 user）之后还有 user/assistant → 40000")
    void rejectsMessageAfterLastUser() {
        // 最后一条是 assistant 而非 user，它不是本轮输入 → 拒绝。同样无需桩
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.begin(
                        req(msg("user", "问"), msg("assistant", "答")), TRACE_ID, OWNER_ID));

        assertEquals(ErrorCode.PARAM_INVALID.getCode(), ex.getCode());
        verify(traceService, never()).initRunning(any());
    }

    @Test
    @DisplayName("system 放在末尾是允许的（常见写法，且不进 messages）")
    void allowsSystemAfterLastUser() {
        stubAgent(infoWithOwner(OWNER_ID));

        ApiChatPrepare prep = service.begin(
                req(msg("user", "你好"), msg("system", "记得用中文")), TRACE_ID, OWNER_ID);

        assertEquals("你好", prep.inputText());
        assertEquals("你是客服助手\n\n记得用中文", prep.agentInfo().systemPrompt());
    }

    @Test
    @DisplayName("role=tool 不支持 → 40000（缺 tool_call_id 配对会让模型 400）")
    void rejectsToolRole() {
        // 同样在归一化阶段就拒，不打桩
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.begin(
                        req(msg("user", "问"), msg("tool", "工具结果"), msg("user", "再问")),
                        TRACE_ID, OWNER_ID));

        assertEquals(ErrorCode.PARAM_INVALID.getCode(), ex.getCode());
        verify(traceService, never()).initRunning(any());
    }

    @Test
    @DisplayName("空内容的历史消息被跳过（与 Python 侧一致，省 token）")
    void blankHistoryMessagesAreSkipped() {
        stubAgent(infoWithOwner(OWNER_ID));

        ApiChatPrepare prep = service.begin(
                req(msg("user", "问"), msg("assistant", "   "), msg("user", "再问")),
                TRACE_ID, OWNER_ID);

        assertEquals(1, prep.history().size(), "空 assistant 被跳过，只剩第一条 user");
    }

    // ---- 参数与终态 ----

    @Test
    @DisplayName("agentId 为空 → 40000")
    void rejectsNullAgentId() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.begin(new ApiChatRequestDTO(null, List.of(msg("user", "hi"))),
                        TRACE_ID, OWNER_ID));
        assertEquals(ErrorCode.PARAM_INVALID.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("messages 为空 → 40000")
    void rejectsEmptyMessages() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.begin(new ApiChatRequestDTO(AGENT_ID, List.of()),
                        TRACE_ID, OWNER_ID));
        assertEquals(ErrorCode.PARAM_INVALID.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("userId 为空 → 40000（user_id 列 NOT NULL，脏值比报错更难查）")
    void rejectsNullUserId() {
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.begin(req(msg("user", "hi")), TRACE_ID, null));
        assertEquals(ErrorCode.PARAM_INVALID.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("finish：写 SUCCEEDED 并透传汇总值")
    void finishWritesSucceeded() {
        stubAgent(infoWithOwner(OWNER_ID));
        ApiChatPrepare prep = service.begin(req(msg("user", "hi")), TRACE_ID, OWNER_ID);
        // 每个参数单独一行：这个重载已有 20 个参数，
        // 挤在一行里数错个数会让 Mockito 报「stubbing 参数不匹配」，
        // 而报错信息只显示 null，排查很费时
        when(traceService.finish(
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(true);

        AgentRunSummary summary = new AgentRunSummary(
                "deepseek-chat", 3L, "{}", 1200, 300, 10, 20, 30, 1, 0, 0, 0,
                // 思考 token 与结束原因：P1 新增，落库后链路页才能看出是否被截断
                40, "stop",
                // 空正文标记：只有 finishReason=length 时才有意义，本用例正常结束
                false,
                // 首响应（含思维链）：与 ttftMs 并列，本用例模拟「思考 200ms 后开始出正文」
                100,
                // 无 token 标记：本用例有产出，必须是 false
                false);
        service.finish(prep, "回答", summary);

        verify(traceService).finish(
                org.mockito.ArgumentMatchers.eq(TRACE_ID),
                org.mockito.ArgumentMatchers.eq(TraceStatus.SUCCEEDED),
                org.mockito.ArgumentMatchers.eq(10),
                org.mockito.ArgumentMatchers.eq(20),
                org.mockito.ArgumentMatchers.eq(30),
                org.mockito.ArgumentMatchers.eq(1),
                org.mockito.ArgumentMatchers.eq(0),
                // 工具失败次数：summary 里给的是 0，与调用方一致
                org.mockito.ArgumentMatchers.eq(0),
                org.mockito.ArgumentMatchers.eq(0),
                org.mockito.ArgumentMatchers.eq(300),
                org.mockito.ArgumentMatchers.eq(1200),
                org.mockito.ArgumentMatchers.eq(3L),
                org.mockito.ArgumentMatchers.eq("deepseek-chat"),
                org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.isNull(),
                // P1 新增：思考 token 与结束原因必须透传到链路表
                org.mockito.ArgumentMatchers.eq(40),
                org.mockito.ArgumentMatchers.eq("stop"),
                // 首响应（含思维链）：与 ttftMs(300) 分开透传，本用例模拟 100
                org.mockito.ArgumentMatchers.eq(100),
                // 压缩耗时：外部入口没有压缩环节，固定 0（不是 null）
                org.mockito.ArgumentMatchers.eq(0),
                // 无 token 标记：本用例有产出
                org.mockito.ArgumentMatchers.eq(false));
    }

    @Test
    @DisplayName("超时写 TIMEOUT 而非 FAILED（否则排障分不清「模型报错」与「链路卡住」）")
    void timeoutWritesTimeoutStatus() {
        stubAgent(infoWithOwner(OWNER_ID));
        ApiChatPrepare prep = service.begin(req(msg("user", "hi")), TRACE_ID, OWNER_ID);
        // timeout 路径走的是 14 参数的重载（不记录工具失败数），桩保持 14 个 any()
        when(traceService.finish(any(), any(), any(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any())).thenReturn(true);

        service.timeout(prep);

        verify(traceService).finish(
                org.mockito.ArgumentMatchers.eq(TRACE_ID),
                org.mockito.ArgumentMatchers.eq(TraceStatus.TIMEOUT),
                any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
                org.mockito.ArgumentMatchers.eq(String.valueOf(ErrorCode.AGENT_TIMEOUT.getCode())),
                any());
    }

    // ---- 历史兜底截断（外部链路不查库，只能在这里兜） ----

    /** 造 history：asks 条「user + assistant」交替，末尾接本轮输入 */
    private ApiChatRequestDTO reqWithHistory(int pairs) {
        List<ApiChatMessageDTO> list = new ArrayList<>();
        for (int i = 0; i < pairs; i++) {
            list.add(msg("user", "问" + i));
            list.add(msg("assistant", "答" + i));
        }
        list.add(msg("user", "本轮问题"));
        return new ApiChatRequestDTO(AGENT_ID, list);
    }

    @Test
    @DisplayName("历史未超限：原样透传，不截断")
    void historyUnderLimitIsKept() {
        stubAgent(infoWithOwner(OWNER_ID));
        when(agentConfigService.historyTurns(any())).thenReturn(10);

        // 3 轮 = 6 条，远小于 10 轮上限
        ApiChatPrepare prep = service.begin(reqWithHistory(3), TRACE_ID, OWNER_ID);

        assertEquals(6, prep.history().size());
    }

    @Test
    @DisplayName("历史超限：按轮数截断，且截断点必须落在 user 上（否则模型收到无提问的助手回复）")
    void historyOverLimitTrimsAtUserBoundary() {
        stubAgent(infoWithOwner(OWNER_ID));
        when(agentConfigService.historyTurns(any())).thenReturn(2);

        // 5 轮 = 10 条 history，上限 2 轮 = 4 条 → 应从末尾保留 4 条，且首条是 user
        ApiChatPrepare prep = service.begin(reqWithHistory(5), TRACE_ID, OWNER_ID);

        assertEquals(4, prep.history().size());
        assertEquals("USER", prep.history().get(0).role(), "截断后第一条必须是 user");
        assertEquals("问3", prep.history().get(0).content());
        assertEquals("ASSISTANT", prep.history().get(3).role());
    }

    @Test
    @DisplayName("边界对齐：窗口起点是 assistant 时必须向前让位到 user（真实场景：调用方回传的历史以半截 assistant 开头）")
    void trimAlignsBackwardToUserWhenWindowStartsAtAssistant() {
        stubAgent(infoWithOwner(OWNER_ID));
        when(agentConfigService.historyTurns(any())).thenReturn(2);

        // 造 assistant 开头、交替、user 结尾的 history（共 8 条）：
        //   idx 0=A(遗留) 1=U 2=A 3=U 4=A 5=U 6=A 7=U(问3)
        // turns=2 → limit=4 → fromIndex = 8-4 = 4 恰好是 assistant → 必须退到 3(user)
        //   正确实现：保留 5 条(问1,答1,问2,答2,问3)，首条 USER
        //   只按条数硬切的错误实现：保留 4 条(答1,问2,答2,问3)，首条 ASSISTANT
        List<ApiChatMessageDTO> list = new ArrayList<>();
        list.add(msg("assistant", "上一轮被截断的半截回复"));   // 0 A
        list.add(msg("user", "问0"));                        // 1 U
        list.add(msg("assistant", "答0"));                   // 2 A
        list.add(msg("user", "问1"));                        // 3 U
        list.add(msg("assistant", "答1"));                   // 4 A
        list.add(msg("user", "问2"));                        // 5 U
        list.add(msg("assistant", "答2"));                   // 6 A
        list.add(msg("user", "问3"));                        // 7 U
        list.add(msg("user", "本轮问题"));

        ApiChatPrepare prep = service.begin(new ApiChatRequestDTO(AGENT_ID, list),
                TRACE_ID, OWNER_ID);

        assertEquals(5, prep.history().size(),
                "让位后应保留 5 条；若为 4 条说明没做边界对齐");
        assertEquals("USER", prep.history().get(0).role(),
                "窗口起点是 assistant 时必须向前让位，否则模型收到「无提问的助手回复」");
        assertEquals("问1", prep.history().get(0).content());
    }

    @Test
    @DisplayName("historyTurns=0：明确不带历史，全部丢弃（0 与 null 语义不同）")
    void zeroTurnsDropsAllHistory() {
        stubAgent(infoWithOwner(OWNER_ID));
        when(agentConfigService.historyTurns(any())).thenReturn(0);

        ApiChatPrepare prep = service.begin(reqWithHistory(3), TRACE_ID, OWNER_ID);

        assertEquals(0, prep.history().size());
        // 本轮输入不受影响
        assertEquals("本轮问题", prep.inputText());
    }

    @Test
    @DisplayName("绝对条数硬上限：historyTurns 配再大也不会超过 400 条（防 OOM）")
    void absoluteMessageCapApplies() {
        stubAgent(infoWithOwner(OWNER_ID));
        when(agentConfigService.historyTurns(any())).thenReturn(100);

        // 200 轮 = 400 条 history，turns*2 = 200 条 < 400 条上限，故按 200 条截断
        ApiChatPrepare prep = service.begin(reqWithHistory(200), TRACE_ID, OWNER_ID);
        assertTrue(prep.history().size() <= 400);

        // 300 轮 = 600 条，此时 turns*2=200 仍更小；把 turns 拉满到超过硬上限才验证到 400
        when(agentConfigService.historyTurns(any())).thenReturn(1000);
        ApiChatPrepare prep2 = service.begin(reqWithHistory(300), TRACE_ID, OWNER_ID);
        assertTrue(prep2.history().size() <= 400,
                "实际 " + prep2.history().size() + " 条，超过硬上限");
    }
}
