package com.minicoze.server.conversation.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import com.minicoze.server.common.document.DocumentTextParser;
import com.minicoze.server.common.storage.OssObjectReader;
import com.minicoze.server.conversation.entity.MessageAttachmentEntity;
import com.minicoze.server.conversation.mapper.MessageAttachmentMapper;
import com.minicoze.server.conversation.service.AttachmentDocumentService;
import com.minicoze.server.file.entity.FileEntity;
import com.minicoze.server.file.service.FileService;

/**
 * 文档注入的预算分配与降级。
 *
 * 重点不在「能不能解析」，而在三件容易出错的事：
 * 1. 预算分配不能让第 2、3 份文档饿死（静默失效）
 * 2. 解析失败不能连累其它份，也不能中断对话
 * 3. 扫描件要给出可执行建议，而不是返回空串
 */
class AttachmentDocumentServiceImplTest {

    private static final Long MSG_ID = 11L;
    private static final Long USER_ID = 43L;
    private static final String TRACE = "abc123";
    private static final int BUDGET = AttachmentDocumentService.INJECT_TOKEN_BUDGET;

    private MessageAttachmentMapper attachmentMapper;
    private FileService fileService;
    private OssObjectReader ossObjectReader;
    private DocumentTextParser parser;
    private AttachmentDocumentServiceImpl service;

    @BeforeEach
    void setUp() {
        attachmentMapper = mock(MessageAttachmentMapper.class);
        fileService = mock(FileService.class);
        ossObjectReader = mock(OssObjectReader.class);
        parser = mock(DocumentTextParser.class);
        service = new AttachmentDocumentServiceImpl(
                attachmentMapper, fileService, ossObjectReader, parser);
    }

    private static MessageAttachmentEntity doc(long id, long fileId, String name) {
        MessageAttachmentEntity e = new MessageAttachmentEntity();
        e.setId(id);
        e.setFileId(fileId);
        e.setFileName(name);
        e.setKind("DOCUMENT");
        return e;
    }

    private void givenFile(long fileId, String name, String ext) {
        FileEntity f = new FileEntity();
        f.setId(fileId);
        f.setFileName(name);
        f.setFileUrl("https://bucket/" + name);
        when(fileService.findVisible(fileId, USER_ID)).thenReturn(f);
        when(ossObjectReader.read("https://bucket/" + name)).thenReturn(new byte[] {1, 2});
        when(parser.parse(any(), eq(ext)))
                .thenReturn(new DocumentTextParser.ParsedText("占位", 0));
    }

    private void givenParsedText(String name, String text) {
        when(ossObjectReader.read("https://bucket/" + name)).thenReturn(new byte[] {1, 2});
        when(parser.parse(any(), any())).thenReturn(
                new DocumentTextParser.ParsedText(text, 0));
    }

    private static String repeat(String unit, int times) {
        return unit.repeat(times);
    }

    @Test
    @DisplayName("没有文档附件：一次外部调用都不发")
    void noDocumentsSkipsEverything() {
        when(attachmentMapper.selectByMessageId(MSG_ID)).thenReturn(List.of());

        assertEquals("", service.describeDocuments(MSG_ID, USER_ID, TRACE, BUDGET));
        verify(ossObjectReader, never()).read(any());
    }

    @Test
    @DisplayName("小文档装得下：全量注入，不加截断提示")
    void smallDocumentIsInjectedFully() {
        String text = repeat("条款", 100);   // 200 字，远小于预算
        when(attachmentMapper.selectByMessageId(MSG_ID))
                .thenReturn(List.of(doc(1L, 100L, "a.txt")));
        givenFile(100L, "a.txt", "txt");
        givenParsedText("a.txt", text);

        String out = service.describeDocuments(MSG_ID, USER_ID, TRACE, BUDGET);

        assertTrue(out.contains(text), "短文档被截断了，不该发生：" + out);
        assertFalse(out.contains("已截断"), "没截断却提示截断，会让用户误以为内容不全：" + out);
    }

    @Test
    @DisplayName("缓存命中：有 doc_text 就不再读 OSS / 不再解析")
    void cachedTextSkipsParsing() {
        MessageAttachmentEntity cached = doc(1L, 100L, "a.txt");
        cached.setDocText("已缓存的正文");
        when(attachmentMapper.selectByMessageId(MSG_ID)).thenReturn(List.of(cached));

        String out = service.describeDocuments(MSG_ID, USER_ID, TRACE, BUDGET);

        assertTrue(out.contains("已缓存的正文"));
        // 每轮重解析 50 页 PDF 要 1~2 秒，缓存存在的意义就在这里
        verify(ossObjectReader, never()).read(any());
        verify(parser, never()).parse(any(), any());
    }

    @Test
    @DisplayName("单份超预算：截断并明确告知原文多少字、注入了多少字")
    void oversizedDocumentIsTruncatedWithNotice() {
        String huge = repeat("字", 200_000);
        when(attachmentMapper.selectByMessageId(MSG_ID))
                .thenReturn(List.of(doc(1L, 100L, "big.txt")));
        givenFile(100L, "big.txt", "txt");
        givenParsedText("big.txt", huge);

        String out = service.describeDocuments(MSG_ID, USER_ID, TRACE, BUDGET);

        assertTrue(out.contains("已截断"), "超预算没有告知用户：" + out);
        assertTrue(out.contains("原文 200000 字"), "没告诉用户原文多大：" + out);
        // 注入正文不该超过预算换算出的字符数（3600），留点余量给提示语
        assertTrue(out.length() < 6000, "注入文本明显超过预算：" + out.length());
    }

    @Test
    @DisplayName("两份小文档都装得下：各自完整注入，不互相挤占")
    void twoSmallDocumentsBothFit() {
        String a = repeat("甲", 500);
        String b = repeat("乙", 500);
        when(attachmentMapper.selectByMessageId(MSG_ID)).thenReturn(List.of(
                doc(1L, 100L, "a.txt"), doc(2L, 200L, "b.txt")));
        givenFile(100L, "a.txt", "txt");
        givenFile(200L, "b.txt", "txt");
        when(ossObjectReader.read(any())).thenReturn(new byte[] {1});
        when(parser.parse(any(), any()))
                .thenReturn(new DocumentTextParser.ParsedText(a, 0))
                .thenReturn(new DocumentTextParser.ParsedText(b, 0));

        String out = service.describeDocuments(MSG_ID, USER_ID, TRACE, BUDGET);

        assertTrue(out.contains(a), "第一份不完整：" + out.substring(0, 200));
        assertTrue(out.contains(b), "第二份不完整：" + out.substring(0, 200));
        assertFalse(out.contains("已截断"), "装得下却截断了：" + out);
    }

    @Test
    @DisplayName("一超一小时内卷：小的拿满，剩余全给大的（不做均分浪费）")
    void leftoverBudgetGoesToOversizedDocument() {
        String small = repeat("小", 600);              // 约 1000 token
        String huge = repeat("大", 50_000);            // 远超预算
        when(attachmentMapper.selectByMessageId(MSG_ID)).thenReturn(List.of(
                doc(1L, 100L, "small.txt"), doc(2L, 200L, "huge.txt")));
        givenFile(100L, "small.txt", "txt");
        givenFile(200L, "huge.txt", "txt");
        when(ossObjectReader.read(any())).thenReturn(new byte[] {1});
        when(parser.parse(any(), any()))
                .thenReturn(new DocumentTextParser.ParsedText(small, 0))
                .thenReturn(new DocumentTextParser.ParsedText(huge, 0));

        String out = service.describeDocuments(MSG_ID, USER_ID, TRACE, BUDGET);

        assertTrue(out.contains(small), "小文档被均分砍掉了，本可以整份给出去：" + out.substring(0, 200));
        assertTrue(out.contains("已截断"), "大文档该被截断并告知：" + out);
    }

    @Test
    @DisplayName("解析失败的那份跳过，其余照常注入")
    void oneFailureDoesNotBlockOthers() {
        String ok = repeat("正", 300);
        when(attachmentMapper.selectByMessageId(MSG_ID)).thenReturn(List.of(
                doc(1L, 100L, "bad.txt"), doc(2L, 200L, "good.txt")));
        givenFile(100L, "bad.txt", "txt");
        when(fileService.findVisible(200L, USER_ID)).thenReturn(fileOf(200L, "good.txt"));
        when(ossObjectReader.read("https://bucket/good.txt")).thenReturn(new byte[] {1});
        when(parser.parse(any(), any())).thenThrow(new IllegalStateException("解析炸了"))
                .thenReturn(new DocumentTextParser.ParsedText(ok, 0));

        String out = service.describeDocuments(MSG_ID, USER_ID, TRACE, BUDGET);

        assertTrue(out.contains(ok), "一份解析失败把另一份也带走了：" + out);
    }

    @Test
    @DisplayName("全是扫描件：给出「改用图片上传」的可执行建议，而不是空串")
    void scannedDocumentsGiveActionableAdvice() {
        when(attachmentMapper.selectByMessageId(MSG_ID))
                .thenReturn(List.of(doc(1L, 100L, "scan.pdf")));
        givenFile(100L, "scan.pdf", "pdf");
        when(parser.parse(any(), any()))
                .thenReturn(new DocumentTextParser.ParsedText("   \n  ", 3));

        String out = service.describeDocuments(MSG_ID, USER_ID, TRACE, BUDGET);

        assertTrue(out.contains("没有可提取的文字"), "扫描件被静默忽略了：" + out);
        assertTrue(out.contains("图片"), "没给出替代方案，用户不知道怎么办：" + out);
    }

    @Test
    @DisplayName("文件不可见（findVisible 返回 null）：跳过该份，绝不读 OSS")
    void invisibleFileIsNeverRead() {
        when(attachmentMapper.selectByMessageId(MSG_ID))
                .thenReturn(List.of(doc(1L, 100L, "other-user.pdf")));
        // 文件已删除、或不属于当前用户
        when(fileService.findVisible(100L, USER_ID)).thenReturn(null);

        String out = service.describeDocuments(MSG_ID, USER_ID, TRACE, BUDGET);

        // 关键断言：一次 OSS 读都不能发生。
        // 只断言「返回了提示」是不够的 —— 即使越权读了别人的文件，
        // 只要读失败也会返回同样的提示，测试照样绿。
        verify(ossObjectReader, never()).read(any());
        assertTrue(out.contains("没有可提取的文字"), "不可见时应按无正文处理：" + out);
    }

    @Test
    @DisplayName("预算为 0（历史已过长）：明确告知未展开，不静默忽略附件")
    void zeroBudgetStillExplainsItself() {
        when(attachmentMapper.selectByMessageId(MSG_ID))
                .thenReturn(List.of(doc(1L, 100L, "a.txt")));

        String out = service.describeDocuments(MSG_ID, USER_ID, TRACE, 0);

        assertTrue(out.contains("上下文已较长"), "没解释为什么没注入：" + out);
        verify(ossObjectReader, never()).read(any());
    }

    @Test
    @DisplayName("char/token 换算与 TokenEstimator 互逆")
    void charTokenConversionIsInverse() {
        // TokenEstimator: tokens = ceil(chars / 0.9 * 1.5)，故 chars ≈ tokens * 0.6
        assertEquals(3600, AttachmentDocumentServiceImpl.charsForTokens(6000));
        assertEquals(0, AttachmentDocumentServiceImpl.charsForTokens(0));
    }

    @Test
    @DisplayName("缓存回填：解析成功后写入 doc_text，供后续轮次复用")
    void parsedTextIsCached() {
        when(attachmentMapper.selectByMessageId(MSG_ID))
                .thenReturn(List.of(doc(1L, 100L, "a.txt")));
        givenFile(100L, "a.txt", "txt");
        givenParsedText("a.txt", "正文内容");

        service.describeDocuments(MSG_ID, USER_ID, TRACE, BUDGET);

        ArgumentCaptor<MessageAttachmentEntity> saved =
                ArgumentCaptor.forClass(MessageAttachmentEntity.class);
        verify(attachmentMapper, atLeastOnce()).updateById(saved.capture());
        List<MessageAttachmentEntity> updates = new ArrayList<>(saved.getAllValues());
        assertTrue(updates.stream().anyMatch(u -> "正文内容".equals(u.getDocText())),
                "解析结果没回填，下一轮会重新解析：" + updates);
    }

    private static FileEntity fileOf(long id, String name) {
        FileEntity f = new FileEntity();
        f.setId(id);
        f.setFileName(name);
        f.setFileUrl("https://bucket/" + name);
        return f;
    }
}