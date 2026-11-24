package com.minicoze.server.conversation.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.minicoze.server.common.storage.OssObjectReader;
import com.minicoze.server.conversation.entity.MessageAttachmentEntity;
import com.minicoze.server.conversation.mapper.MessageAttachmentMapper;
import com.minicoze.server.conversation.service.VisionContext;
import com.minicoze.server.conversation.service.VisionService;
import com.minicoze.server.file.entity.FileEntity;
import com.minicoze.server.file.service.FileService;
import com.minicoze.server.modelmanagement.service.ModelGatewayService;
import com.minicoze.server.modelmanagement.vo.ModelCredentialsVO;

/**
 * 图片转文字的边界行为。
 *
 * 这一层是「增强」而不是「主链路」，所以大半用例都在钉**降级**：
 * 配置缺失、文件读不到、上游报错、写库失败，任何一种都不能让用户发不出消息。
 *
 * 另一半钉的是「别把增强当主功能」：没配视觉模型时一次外部调用都不该发生
 * —— 否则每个纯文字对话都白多一次凭据查询。
 */
class AttachmentVisionServiceImplTest {

    private static final Long MSG_ID = 11L;
    private static final Long VISION_ID = 2122324529656360962L;
    private static final Long USER_ID = 43L;
    private static final String TRACE = "abc123";
    private static final String FILE_URL = "https://bucket.oss-cn-beijing.aliyuncs.com/a.png";

    private MessageAttachmentMapper attachmentMapper;
    private FileService fileService;
    private OssObjectReader ossObjectReader;
    private ModelGatewayService modelGatewayService;
    private VisionService visionService;
    private AttachmentVisionServiceImpl service;

    @BeforeEach
    void setUp() {
        attachmentMapper = org.mockito.Mockito.mock(MessageAttachmentMapper.class);
        fileService = org.mockito.Mockito.mock(FileService.class);
        ossObjectReader = org.mockito.Mockito.mock(OssObjectReader.class);
        modelGatewayService = org.mockito.Mockito.mock(ModelGatewayService.class);
        visionService = org.mockito.Mockito.mock(VisionService.class);
        service = new AttachmentVisionServiceImpl(attachmentMapper, fileService,
                ossObjectReader, modelGatewayService, visionService);
    }

    private static MessageAttachmentEntity attachment(long id, String kind, long fileId) {
        MessageAttachmentEntity e = new MessageAttachmentEntity();
        e.setId(id);
        e.setFileId(fileId);
        e.setKind(kind);
        return e;
    }

    private static FileEntity file(long id) {
        FileEntity f = new FileEntity();
        f.setId(id);
        f.setFileUrl(FILE_URL);
        f.setMimeType("image/png");
        return f;
    }

    private void credentialsOk() {
        when(modelGatewayService.credentials(VISION_ID)).thenReturn(
                new ModelCredentialsVO(String.valueOf(VISION_ID), "glm-4.6v-flashx", "vision",
                        "openai", "https://open.bigmodel.cn/api/paas/v4", "sk-test"));
        when(visionService.available(any(VisionContext.class))).thenReturn(true);
    }

    @Test
    @DisplayName("没配视觉模型：一次凭据查询都不发，直接返回空串")
    void noVisionConfigSkipsEverything() {
        assertEquals("", service.describeImages(MSG_ID, null, USER_ID, TRACE));

        // 这是成本约束：每个纯文字对话都不该白白查一次模型配置
        verify(modelGatewayService, never()).credentials(anyLong());
        verify(attachmentMapper, never()).selectByMessageId(anyLong());
    }

    @Test
    @DisplayName("只有文档附件：不走视觉（文档由文本提取链路处理）")
    void documentOnlyReturnsEmpty() {
        when(attachmentMapper.selectByMessageId(MSG_ID))
                .thenReturn(List.of(attachment(1L, "DOCUMENT", 100L)));

        assertEquals("", service.describeImages(MSG_ID, VISION_ID, USER_ID, TRACE));
        verify(visionService, never()).describe(any(), any(), any(), any());
    }

    @Test
    @DisplayName("正常路径：描述拼成带编号的文本块，并回填 vision_summary")
    void happyPathBuildsBlockAndPersists() {
        credentialsOk();
        when(attachmentMapper.selectByMessageId(MSG_ID))
                .thenReturn(List.of(attachment(1L, "IMAGE", 100L)));
        when(fileService.findVisible(100L, USER_ID)).thenReturn(file(100L));
        when(ossObjectReader.read(FILE_URL)).thenReturn(new byte[] {1, 2, 3});
        when(visionService.describe(any(VisionContext.class), any(), eq("image/png"), eq(TRACE), any()))
                .thenReturn("一张柱状图，横轴是月份");

        String text = service.describeImages(MSG_ID, VISION_ID, USER_ID, TRACE);

        assertTrue(text.contains("[图片 1 的内容]"), "缺少图片编号，模型无法对应到第几张：" + text);
        assertTrue(text.contains("一张柱状图，横轴是月份"), "描述没进上下文：" + text);
        assertTrue(text.startsWith("\n\n"), "描述块必须与用户原文分段，直接粘连会读成一句话");

        ArgumentCaptor<MessageAttachmentEntity> saved =
                ArgumentCaptor.forClass(MessageAttachmentEntity.class);
        verify(attachmentMapper).updateById(saved.capture());
        assertEquals("一张柱状图，横轴是月份", saved.getValue().getVisionSummary());
        assertEquals(false, saved.getValue().getVisionFailed());
    }

    @Test
    @DisplayName("视觉模型凭据取不到：降级为纯文本，不抛异常")
    void missingCredentialsDegrades() {
        when(modelGatewayService.credentials(VISION_ID)).thenReturn(null);
        when(attachmentMapper.selectByMessageId(MSG_ID))
                .thenReturn(List.of(attachment(1L, "IMAGE", 100L)));

        assertEquals("", service.describeImages(MSG_ID, VISION_ID, USER_ID, TRACE));
    }

    @Test
    @DisplayName("取凭据抛异常（模型被删除/停用）：同样降级，不能让对话起不来")
    void credentialsThrowsDegrades() {
        when(modelGatewayService.credentials(VISION_ID))
                .thenThrow(new IllegalStateException("模型配置不存在"));
        when(attachmentMapper.selectByMessageId(MSG_ID))
                .thenReturn(List.of(attachment(1L, "IMAGE", 100L)));

        assertEquals("", service.describeImages(MSG_ID, VISION_ID, USER_ID, TRACE));
    }

    @Test
    @DisplayName("两张图中有一张读不到：只标记失败的那张，另一张照常给描述")
    void partialFailureKeepsSucceeded() {
        credentialsOk();
        when(attachmentMapper.selectByMessageId(MSG_ID)).thenReturn(List.of(
                attachment(1L, "IMAGE", 100L),
                attachment(2L, "IMAGE", 200L)));
        when(fileService.findVisible(100L, USER_ID)).thenReturn(file(100L));
        when(fileService.findVisible(200L, USER_ID)).thenReturn(file(200L));
        when(ossObjectReader.read(FILE_URL))
                .thenReturn(new byte[] {1})
                .thenThrow(new IllegalStateException("OSS 404"));
        when(visionService.describe(any(VisionContext.class), any(), eq("image/png"), eq(TRACE), any()))
                .thenReturn("第一张的描述");

        String text = service.describeImages(MSG_ID, VISION_ID, USER_ID, TRACE);

        assertTrue(text.contains("第一张的描述"), "成功的那张不能被失败的那张连累：" + text);
        assertFalse(text.contains("共 2 张"), "成功计数应只算真正拿到描述的，实际文案：" + text);

        List<MessageAttachmentEntity> updates = new ArrayList<>();
        ArgumentCaptor<MessageAttachmentEntity> saved =
                ArgumentCaptor.forClass(MessageAttachmentEntity.class);
        verify(attachmentMapper, org.mockito.Mockito.atLeast(1)).updateById(saved.capture());
        updates.addAll(saved.getAllValues());
        assertTrue(updates.stream().anyMatch(u -> Boolean.TRUE.equals(u.getVisionFailed())),
                "失败的那张必须标 visionFailed=true，否则前端分不清「没描述」与「调用挂了」");
        assertTrue(updates.stream().anyMatch(u -> u.getVisionSummary() != null),
                "成功的那张必须回填 visionSummary");
    }

    @Test
    @DisplayName("全部失败：返回空串，调用方按纯文本继续")
    void allFailedReturnsEmpty() {
        credentialsOk();
        when(attachmentMapper.selectByMessageId(MSG_ID))
                .thenReturn(List.of(attachment(1L, "IMAGE", 100L)));
        when(fileService.findVisible(100L, USER_ID)).thenReturn(file(100L));
        when(ossObjectReader.read(FILE_URL)).thenThrow(new IllegalStateException("OSS 挂了"));

        assertEquals("", service.describeImages(MSG_ID, VISION_ID, USER_ID, TRACE));
    }

    @Test
    @DisplayName("上游返回空描述：按失败处理，不往上下文塞空段落")
    void blankDescriptionCountsAsFailure() {
        credentialsOk();
        when(attachmentMapper.selectByMessageId(MSG_ID))
                .thenReturn(List.of(attachment(1L, "IMAGE", 100L)));
        when(fileService.findVisible(100L, USER_ID)).thenReturn(file(100L));
        when(ossObjectReader.read(FILE_URL)).thenReturn(new byte[] {1});
        when(visionService.describe(any(VisionContext.class), any(), any(), any(), any()))
                .thenReturn("   ");

        assertEquals("", service.describeImages(MSG_ID, VISION_ID, USER_ID, TRACE));
    }

    @Test
    @DisplayName("回填数据库失败：描述已经拼好了，本轮仍要正常返回")
    void dbUpdateFailureDoesNotLoseDescription() {
        credentialsOk();
        when(attachmentMapper.selectByMessageId(MSG_ID))
                .thenReturn(List.of(attachment(1L, "IMAGE", 100L)));
        when(fileService.findVisible(100L, USER_ID)).thenReturn(file(100L));
        when(ossObjectReader.read(FILE_URL)).thenReturn(new byte[] {1});
        when(visionService.describe(any(VisionContext.class), any(), any(), any(), any()))
                .thenReturn("描述内容");
        when(attachmentMapper.updateById(any(MessageAttachmentEntity.class)))
                .thenThrow(new IllegalStateException("DB 挂了"));

        String text = service.describeImages(MSG_ID, VISION_ID, USER_ID, TRACE);

        assertTrue(text.contains("描述内容"),
                "写库失败不该让用户丢掉这次图片理解的结果：" + text);
    }

    @Test
    @DisplayName("超过 3 张只描述前 3 张：与附件上限对齐，避免一次打开过多长连接")
    void limitsImageCount() {
        credentialsOk();
        when(attachmentMapper.selectByMessageId(MSG_ID)).thenReturn(List.of(
                attachment(1L, "IMAGE", 101L),
                attachment(2L, "IMAGE", 102L),
                attachment(3L, "IMAGE", 103L),
                attachment(4L, "IMAGE", 104L)));
        for (long id = 101L; id <= 104L; id++) {
            when(fileService.findVisible(id, USER_ID)).thenReturn(file(id));
        }
        when(ossObjectReader.read(FILE_URL)).thenReturn(new byte[] {1});
        when(visionService.describe(any(VisionContext.class), any(), any(), any(), any()))
                .thenReturn("d");

        String text = service.describeImages(MSG_ID, VISION_ID, USER_ID, TRACE);

        assertTrue(text.contains("共 3 张"), "应只处理前 3 张，实际文案：" + text);
    }
}