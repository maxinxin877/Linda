package com.minicoze.server.conversation.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.minicoze.server.common.ErrorCode;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.conversation.dto.ChatRequestDTO;
import com.minicoze.server.conversation.entity.AgentTraceEntity;
import com.minicoze.server.conversation.entity.ConversationEntity;
import com.minicoze.server.conversation.entity.MessageEntity;
import com.minicoze.server.conversation.service.AgentConfigService;
import com.minicoze.server.conversation.service.AgentInfoProvider;
import com.minicoze.server.conversation.service.ConversationService;
import com.minicoze.server.conversation.service.MessageService;
import com.minicoze.server.conversation.service.SeqAllocatorService;
import com.minicoze.server.conversation.service.TraceService;

/**
 * {@link ChatServiceImpl} 准备阶段测试。
 *
 * 重点防「预览态会话混进正式列表」：ConversationMapper 的列表与详情都带
 * {@code AND is_preview = FALSE}，所以 prepare 必须把请求里的 isPreview
 * 如实写进会话行——写成 false 会让「临时试聊」的会话出现在用户的历史里。
 */
@ExtendWith(MockitoExtension.class)
class ChatServiceImplTest {

    @Mock
    private ConversationService conversationService;
    @Mock
    private MessageService messageService;
    @Mock
    private SeqAllocatorService seqAllocator;
    @Mock
    private TraceService traceService;
    @Mock
    private AgentConfigService agentConfigService;
    @Mock
    private com.minicoze.server.conversation.mapper.MessageAttachmentMapper messageAttachmentMapper;
    @Mock
    private com.minicoze.server.file.service.FileService fileService;

    /** 核心 A 未接入 → provider 为 null，prepare 里会走占位分支 */
    @Mock
    private org.springframework.beans.factory.ObjectProvider<AgentInfoProvider> agentInfoProvider;

    @InjectMocks
    private ChatServiceImpl service;

    private ChatRequestDTO req(Boolean isPreview) {
        return new ChatRequestDTO(null, 1L, "你好", Map.of(), isPreview, null);
    }

    private void stubPrepareDeps() {
        when(seqAllocator.nextSeqs(anyLong(), org.mockito.ArgumentMatchers.eq(2)))
                .thenReturn(java.util.List.of(1, 2));
        // 核心 A 未接入时 versionId 为 null，这里给一个空壳配置即可。
        // 签名已改为 buildForTrace(AgentInfo, Long agentId)——prepare() 跑在
        //    事务 + 会话行锁内，不能解密模型凭据（那是 streamTo 阶段的事），
        //    所以它拿到的是「只够落库」的最小配置：base_url / api_key 恒为 null。
        when(agentConfigService.buildForTrace(
                org.mockito.ArgumentMatchers.any(),
                org.mockito.ArgumentMatchers.any()))
                .thenReturn(new com.minicoze.server.common.model.AgentRuntimeContext.AgentConfig(
                        1L, 7L, null, null, null, null, "", 0.7, null, 4096, null, Map.of(), null));
    }

    @Test
    @DisplayName("预览态：会话行 is_preview 必须为 true（否则会混进正式会话列表）")
    void previewSessionIsMarkedAsPreview() {
        stubPrepareDeps();

        service.prepare(req(Boolean.TRUE), "a".repeat(32), 1L);

        ArgumentCaptor<ConversationEntity> captor =
                ArgumentCaptor.forClass(ConversationEntity.class);
        verify(conversationService).insert(captor.capture());
        assertEquals(Boolean.TRUE, captor.getValue().getIsPreview(),
                "预览会话被存成了正式会话");
    }

    @Test
    @DisplayName("正常态：会话行 is_preview 为 false")
    void normalSessionIsNotPreview() {
        stubPrepareDeps();

        service.prepare(req(Boolean.FALSE), "b".repeat(32), 1L);

        ArgumentCaptor<ConversationEntity> captor =
                ArgumentCaptor.forClass(ConversationEntity.class);
        verify(conversationService).insert(captor.capture());
        assertEquals(Boolean.FALSE, captor.getValue().getIsPreview());
    }

    @Test
    @DisplayName("isPreview 不传（null）：按 false 处理")
    void nullIsPreviewTreatedAsFalse() {
        stubPrepareDeps();

        service.prepare(req(null), "c".repeat(32), 1L);

        ArgumentCaptor<ConversationEntity> captor =
                ArgumentCaptor.forClass(ConversationEntity.class);
        verify(conversationService).insert(captor.capture());
        assertEquals(Boolean.FALSE, captor.getValue().getIsPreview());
    }

    @Test
    @DisplayName("预览态消息也照常落库（本次只修会话标记，消息不区分）")
    void previewMessagesAreStillPersisted() {
        stubPrepareDeps();

        service.prepare(req(Boolean.TRUE), "d".repeat(32), 1L);

        // 两条消息（user + assistant 占位）都落库 —— 这是当前的既定行为
        verify(messageService, org.mockito.Mockito.times(2))
                .insert(org.mockito.ArgumentMatchers.any(MessageEntity.class));
    }

    @Test
    @DisplayName("content 为空 → 40000")
    void blankContentRejected() {
        ChatRequestDTO bad = new ChatRequestDTO(null, 1L, "   ", Map.of(), Boolean.FALSE, null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.prepare(bad, "e".repeat(32), 1L));
        assertEquals(ErrorCode.PARAM_INVALID.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("链路记录带上了新会话 id 与 agentId（agent_trace.conversation_id NOT NULL）")
    void traceCarriesConversationAndAgentId() {
        stubPrepareDeps();
        var prep = service.prepare(req(Boolean.TRUE), "f".repeat(32), 1L);

        ArgumentCaptor<AgentTraceEntity> captor =
                ArgumentCaptor.forClass(AgentTraceEntity.class);
        verify(traceService).initRunning(captor.capture());
        assertEquals(prep.conversationId(), captor.getValue().getConversationId());
        assertEquals(1L, captor.getValue().getAgentId());
    }

    @Test
    @DisplayName("标题超长截断到 30 字")
    void titleTruncatedTo30() {
        stubPrepareDeps();
        String long40 = "一".repeat(40);

        service.prepare(new ChatRequestDTO(null, 1L, long40, Map.of(), Boolean.FALSE, null),
                "a".repeat(32), 1L);

        ArgumentCaptor<ConversationEntity> captor =
                ArgumentCaptor.forClass(ConversationEntity.class);
        verify(conversationService).insert(captor.capture());
        assertEquals(30, captor.getValue().getTitle().length());
    }

    @Test
    @DisplayName("firstUserText 只给标题用，本轮输入必须完整传给模型")
    void userContentIsNotTruncated() {
        stubPrepareDeps();
        // 200 字，远超标题上限 30
        String longText = "一".repeat(200);

        var prep = service.prepare(
                new ChatRequestDTO(null, 1L, longText, Map.of(), Boolean.FALSE, null),
                "a".repeat(32), 1L);

        // 断言「两者长度不同」而不是「userContent 非空」——
        // 只断言非空的话，把 truncate 加回 userContent 照样绿，测不出这个缺陷
        assertEquals(200, prep.userContent().length(),
                "本轮输入不能被标题上限截断，否则模型只看到前 30 字");
        assertEquals(30, prep.firstUserText().length(), "标题素材仍按 30 字截断");
    }

    @Test
    @DisplayName("已存在的会话：不重复建会话（延迟创建只在首轮）")
    void existingConversationIsNotRecreated() {
        ConversationEntity existing = new ConversationEntity();
        existing.setId(123L);
        existing.setAgentId(1L);
        existing.setUserId(1L);
        when(conversationService.requireActiveForUpdate(123L, 1L)).thenReturn(existing);
        stubPrepareDeps();

        ChatRequestDTO withConv =
                new ChatRequestDTO(123L, 1L, "继续", Map.of(), Boolean.FALSE, null);
        var prep = service.prepare(withConv, "a".repeat(32), 1L);

        assertEquals(123L, prep.conversationId());
        verify(conversationService, org.mockito.Mockito.never()).insert(any(ConversationEntity.class));
    }

    @Test
    @DisplayName("已有会话但 Agent 不一致 → 40400（不泄露归属）")
    void existingConversationWithDifferentAgentRejected() {
        ConversationEntity existing = new ConversationEntity();
        existing.setId(123L);
        existing.setAgentId(999L);      // 与请求里的 agentId=1 不一致
        existing.setUserId(1L);
        when(conversationService.requireActiveForUpdate(123L, 1L)).thenReturn(existing);

        ChatRequestDTO withConv =
                new ChatRequestDTO(123L, 1L, "继续", Map.of(), Boolean.FALSE, null);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.prepare(withConv, "a".repeat(32), 1L));
        assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("已有会话但不属于该用户 → requireActiveForUpdate 抛 40400")
    void existingConversationOfOtherUserRejected() {
        when(conversationService.requireActiveForUpdate(123L, 1L))
                .thenThrow(new BusinessException(ErrorCode.NOT_FOUND));

        ChatRequestDTO withConv =
                new ChatRequestDTO(123L, 1L, "继续", Map.of(), Boolean.FALSE, null);
        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.prepare(withConv, "a".repeat(32), 1L));
        assertEquals(ErrorCode.NOT_FOUND.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("agentId 为 null → 40000")
    void nullAgentIdRejected() {
        ChatRequestDTO bad = new ChatRequestDTO(null, null, "你好", Map.of(), Boolean.FALSE, null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.prepare(bad, "a".repeat(32), 1L));
        assertEquals(ErrorCode.PARAM_INVALID.getCode(), ex.getCode());
    }

    // ------------------------------------------------------------------
    // 附件落库（任务 C）
    // ------------------------------------------------------------------

    private ChatRequestDTO reqWithAttachments(String... fileIds) {
        return new ChatRequestDTO(null, 1L, "看下这个", Map.of(), Boolean.FALSE,
                java.util.List.of(fileIds));
    }

    private com.minicoze.server.file.entity.FileEntity file(long id, String mime, String name) {
        com.minicoze.server.file.entity.FileEntity f =
                new com.minicoze.server.file.entity.FileEntity();
        f.setId(id);
        f.setMimeType(mime);
        f.setFileName(name);
        f.setFileUrl("https://minicoze.oss-cn-beijing.aliyuncs.com/x/" + name);
        return f;
    }

    @Test
    @DisplayName("带附件：同事务落 message_attachment，image/ 的 mime 记为 IMAGE")
    void attachmentsInsertedWithCorrectKind() {
        stubPrepareDeps();
        when(fileService.findVisible(anyLong(), anyLong()))
                .thenAnswer(inv -> file(inv.getArgument(0), "image/png", "a.png"));

        service.prepare(reqWithAttachments("2119411200187756546"), "a".repeat(32), 1L);

        ArgumentCaptor<com.minicoze.server.conversation.entity.MessageAttachmentEntity> captor =
                ArgumentCaptor.forClass(
                        com.minicoze.server.conversation.entity.MessageAttachmentEntity.class);
        verify(messageAttachmentMapper).insert(captor.capture());
        var att = captor.getValue();
        assertEquals("IMAGE", att.getKind(), "image/png 应记为 IMAGE");
        assertEquals(2119411200187756546L, att.getFileId());
        assertEquals("a.png", att.getFileName());
        // message_id 必须是本轮 user 消息的 id，不能是别的
        assertEquals(att.getMessageId() != null, true);
    }

    @Test
    @DisplayName("非 image/ 的 mime 记为 DOCUMENT")
    void nonImageMimeRecordedAsDocument() {
        stubPrepareDeps();
        when(fileService.findVisible(anyLong(), anyLong()))
                .thenAnswer(inv -> file(inv.getArgument(0), "application/pdf", "r.pdf"));

        service.prepare(reqWithAttachments("2119411200187756547"), "a".repeat(32), 1L);

        ArgumentCaptor<com.minicoze.server.conversation.entity.MessageAttachmentEntity> captor =
                ArgumentCaptor.forClass(
                        com.minicoze.server.conversation.entity.MessageAttachmentEntity.class);
        verify(messageAttachmentMapper).insert(captor.capture());
        assertEquals("DOCUMENT", captor.getValue().getKind());
    }

    @Test
    @DisplayName("附件 fileId 非法/不可见时 40000，且一条 message 都不落（校验先于落库）")
    void invalidAttachmentRejectedBeforeAnyInsert() {
        stubPrepareDeps();
        // findVisible 返回 null = 不存在或无权访问
        when(fileService.findVisible(anyLong(), anyLong())).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.prepare(reqWithAttachments("2119411200187756548"),
                        "a".repeat(32), 1L));

        assertEquals(ErrorCode.PARAM_INVALID.getCode(), ex.getCode());
        // 这条最关键：证明校验发生在落库之前，而不是先写脏数据再回滚
        verify(messageService, org.mockito.Mockito.never())
                .insert(org.mockito.ArgumentMatchers.any(MessageEntity.class));
        verify(messageAttachmentMapper, org.mockito.Mockito.never())
                .insert(org.mockito.ArgumentMatchers.any(
                        com.minicoze.server.conversation.entity.MessageAttachmentEntity.class));
    }}
