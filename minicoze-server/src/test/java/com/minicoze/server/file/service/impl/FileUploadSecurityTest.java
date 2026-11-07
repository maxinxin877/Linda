package com.minicoze.server.file.service.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.aliyun.oss.OSS;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.common.storage.OssObjectReader;
import com.minicoze.server.file.entity.FileEntity;
import com.minicoze.server.file.mapper.FileMapper;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 上传安全约束。
 *
 * <p>为什么单独测这组：改造前 /upload 完全不校验文件类型，
 * 实测可以直接上传 .exe —— 这里每条用例都对应一个改造前"能过"的输入。
 */
@DisplayName("文件上传 - 类型与安全校验")
class FileUploadSecurityTest {

    private FileServiceImpl service;
    private FileMapper fileMapper;
    private OssObjectReader ossObjectReader;
    private OSS oss;

    @BeforeEach
    void setUp() {
        oss = mock(OSS.class);
        fileMapper = mock(FileMapper.class);
        ossObjectReader = mock(OssObjectReader.class);
        service = new FileServiceImpl(oss, fileMapper, ossObjectReader);
        // @Value 字段在纯单测里不走 Spring 注入，用反射塞值，避免为了两个字符串起上下文
        setField(service, "bucketName", "test-bucket");
        setField(service, "endpoint", "oss-cn-test.aliyuncs.com");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    /** 往 SecurityContext 塞一个已认证用户；CurrentUserHolder 只读这里 */
    private static void loginAs(long userId) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(String.valueOf(userId), null, java.util.List.of()));
    }

    private static void setField(Object target, String name, Object value) {
        try {
            java.lang.reflect.Field field = target.getClass().getDeclaredField(name);
            field.setAccessible(true);
            field.set(target, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static MockMultipartFile file(String name, byte[] content) {
        return new MockMultipartFile("file", name, "application/octet-stream", content);
    }

    /** 真实 PNG 头 */
    private static byte[] pngBytes() {
        byte[] head = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        byte[] body = "rest-of-png".getBytes(StandardCharsets.ISO_8859_1);
        byte[] all = new byte[head.length + body.length];
        System.arraycopy(head, 0, all, 0, head.length);
        System.arraycopy(body, 0, all, head.length, body.length);
        return all;
    }

    /** Windows PE 头（MZ） */
    private static byte[] exeBytes() {
        return new byte[] {'M', 'Z', (byte) 0x90, 0x00, 0x03, 0x00, 0x00, 0x00};
    }

    @Test
    @DisplayName("上传 .exe → 拒绝（改造前会成功）")
    void rejectsExe() {
        MockMultipartFile exe = file("evil.exe", exeBytes());

        assertThatThrownBy(() -> service.uploadFile(exe, "file"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不支持的文件格式");

        verify(oss, never()).putObject(anyString(), anyString(), any(java.io.InputStream.class));
    }

    @Test
    @DisplayName("MZ 头伪装成 .png → 拒绝")
    void rejectsExeRenamedToPng() {
        MockMultipartFile f = file("fake.png", exeBytes());

        assertThatThrownBy(() -> service.uploadFile(f, "file"))
                .isInstanceOf(BusinessException.class);

        verify(oss, never()).putObject(anyString(), anyString(), any(java.io.InputStream.class));
    }

    @Test
    @DisplayName("PNG 内容改名成 .txt → 拒绝（文本类不能是二进制）")
    void rejectsPngRenamedToTxt() {
        MockMultipartFile f = file("fake.txt", pngBytes());

        assertThatThrownBy(() -> service.uploadFile(f, "file"))
                .isInstanceOf(BusinessException.class);

        verify(oss, never()).putObject(anyString(), anyString(), any(java.io.InputStream.class));
    }

    @Test
    @DisplayName("type 路径穿越 → 拒绝且不能是 500")
    void rejectsPathTraversalType() {
        MockMultipartFile f = file("ok.png", pngBytes());

        assertThatThrownBy(() -> service.uploadFile(f, "../../../evil"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不支持的上传类型");

        verify(oss, never()).putObject(anyString(), anyString(), any(java.io.InputStream.class));
    }

    @Test
    @DisplayName("type 为空 → 拒绝")
    void rejectsBlankType() {
        MockMultipartFile f = file("ok.png", pngBytes());

        assertThatThrownBy(() -> service.uploadFile(f, ""))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    @DisplayName("0 字节文件 → 拒绝")
    void rejectsEmptyFile() {
        MockMultipartFile f = file("empty.png", new byte[0]);

        assertThatThrownBy(() -> service.uploadFile(f, "file"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("文件内容为空");
    }

    @Test
    @DisplayName("无后缀文件 → 拒绝")
    void rejectsNoExtension() {
        MockMultipartFile f = file("noext", pngBytes());

        assertThatThrownBy(() -> service.uploadFile(f, "file"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不支持的文件格式");
    }

    @Test
    @DisplayName("正常 PNG → 通过，且写入 uploaderId")
    void acceptsRealPng() {
        loginAs(9001L);
        // insert 时不返回主键，这里只要验证流程走通与字段写入
        when(fileMapper.insert(any(FileEntity.class))).thenReturn(1);

        FileEntity entity = service.uploadFile(file("ok.png", pngBytes()), "image");

        assertThat(entity.getUploaderId()).isEqualTo("9001");
        assertThat(entity.getFileType()).isEqualTo("image");
        assertThat(entity.getFileUrl()).startsWith("https://test-bucket.oss-cn-test.aliyuncs.com/image/");
        verify(oss).putObject(anyString(), anyString(), any(java.io.InputStream.class));
    }

    @Test
    @DisplayName("avatar 通道不允许 gif（只放 png/jpg/jpeg/webp）")
    void avatarRejectsGif() {
        byte[] gif = {'G', 'I', 'F', '8', '9', 'a', 0, 0};

        assertThatThrownBy(() -> service.uploadFile(file("a.gif", gif), "avatar"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不支持的文件格式");
    }
}
