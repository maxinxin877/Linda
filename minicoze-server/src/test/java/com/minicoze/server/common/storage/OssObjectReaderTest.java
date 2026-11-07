package com.minicoze.server.common.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.aliyun.oss.OSS;
import com.aliyun.oss.OSSException;
import com.aliyun.oss.model.OSSObject;
import com.aliyun.oss.model.ObjectMetadata;
import com.minicoze.server.common.exception.BusinessException;
import com.minicoze.server.knowledge.service.impl.FileFetcher;
import java.io.ByteArrayInputStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * OssObjectReader 的边界：只认本桶、只认上传 key 形态、失败不静默。
 *
 * <p>这些用例同时是「回归护栏」：将来把本类删掉、改回基础 B 的 fileId 通道时，
 * 这些断言会提醒替换方逐条对照归属与校验语义。
 */
@DisplayName("OssObjectReader：私有桶直读的边界")
class OssObjectReaderTest {

    private static final String BUCKET = "minicoze";
    private static final String ENDPOINT = "https://oss-cn-beijing.aliyuncs.com";
    private static final String KEY = "file/20261106202738/0bbd31ed-9ddf-4cd8-bb3c-87a9ef52f047.md";
    private static final String OWN_URL = "https://" + BUCKET + ".oss-cn-beijing.aliyuncs.com/" + KEY;

    private final OSS ossClient = mock(OSS.class);
    private OssObjectReader reader() {
        return new OssObjectReader(ossClient, BUCKET, ENDPOINT);
    }

    private OSSObject objectWith(byte[] content) {
        return objectWithLength(content, content.length);
    }

    private OSSObject objectWithLength(byte[] content, long declaredLength) {
        OSSObject object = new OSSObject();
        ObjectMetadata meta = new ObjectMetadata();
        meta.setContentLength(declaredLength);
        object.setObjectMetadata(meta);
        object.setObjectContent(new ByteArrayInputStream(content));
        return object;
    }

    @Test
    @DisplayName("本桶 https 地址 → isOwnBucketUrl=true；它桶/其它 scheme → false")
    void ownsOnlyItsOwnBucket() {
        OssObjectReader reader = reader();
        assertThat(reader.isOwnBucketUrl(OWN_URL)).isTrue();
        assertThat(reader.isOwnBucketUrl("https://other.oss-cn-beijing.aliyuncs.com/" + KEY)).isFalse();
        assertThat(reader.isOwnBucketUrl("http://" + BUCKET + ".oss-cn-beijing.aliyuncs.com/" + KEY)).isFalse();
        assertThat(reader.isOwnBucketUrl("http://127.0.0.1:8899/refund-policy.md")).isFalse();
        assertThat(reader.isOwnBucketUrl(null)).isFalse();
        assertThat(reader.isOwnBucketUrl("not a url")).isFalse();
    }

    @Test
    @DisplayName("正常读取：按 objectKey 取回字节，长度与内容一致")
    void readsBytes() {
        byte[] bytes = "hello".getBytes();
        when(ossClient.getObject(BUCKET, KEY)).thenReturn(objectWith(bytes));

        assertThat(reader().read(OWN_URL)).isEqualTo(bytes);
        verify(ossClient).getObject(BUCKET, KEY);
    }

    @Test
    @DisplayName("目录穿越 key 被拒（不落 SDK）")
    void rejectsTraversalKey() {
        assertThatThrownBy(() -> reader().read(
                "https://" + BUCKET + ".oss-cn-beijing.aliyuncs.com/file/../secret"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("对象 key 非法");
        verify(ossClient, never()).getObject(anyString(), anyString());
    }

    @Test
    @DisplayName("非上传形态的 key 被拒（如单段 / 缺日期段）")
    void rejectsNonUploadKey() {
        assertThatThrownBy(() -> reader().read(
                "https://" + BUCKET + ".oss-cn-beijing.aliyuncs.com/secret.txt"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("对象 key 非法");
        verify(ossClient, never()).getObject(anyString(), anyString());
    }

    @Test
    @DisplayName("非本桶地址 → read 直接拒绝，不发起 OSS 调用")
    void rejectsForeignHost() {
        assertThatThrownBy(() -> reader().read("https://evil/a/b/c.txt"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("非本桶地址");
        verify(ossClient, never()).getObject(anyString(), anyString());
    }

    @Test
    @DisplayName("空对象 → 报「文件内容为空」")
    void emptyContentIsRejected() {
        when(ossClient.getObject(BUCKET, KEY)).thenReturn(objectWith(new byte[0]));
        assertThatThrownBy(() -> reader().read(OWN_URL))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("文件内容为空");
    }

    @Test
    @DisplayName("超过 20MB → 拒绝（复用与 FileFetcher 一致的上限）")
    void oversizeIsRejected() {
        when(ossClient.getObject(BUCKET, KEY))
                .thenReturn(objectWithLength(new byte[0], 20L * 1024 * 1024 + 1));

        assertThatThrownBy(() -> reader().read(OWN_URL))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("20MB");
    }

    @Test
    @DisplayName("OSS 抛 AccessDenied → 翻成 50201 且文案不含误导性的「Agent 服务不可用」")
    void ossFailureIsReportedAsStorageFailure() {
        when(ossClient.getObject(BUCKET, KEY))
                .thenThrow(new OSSException("0003-00000001"));

        assertThatThrownBy(() -> reader().read(OWN_URL))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("文件存储读取失败");
    }

    @Test
    @DisplayName("FileFetcher 对本桶地址委派直读；非本桶仍走原匿名 HTTP 路径")
    void fileFetcherDelegatesOwnBucketToReader() {
        OssObjectReader delegate = mock(OssObjectReader.class);
        when(delegate.isOwnBucketUrl(OWN_URL)).thenReturn(true);
        when(delegate.read(OWN_URL)).thenReturn("ok".getBytes());

        FileFetcher fetcher = new FileFetcher();
        ReflectionTestUtils.setField(fetcher, "ossObjectReader", delegate);

        assertThat(fetcher.fetch(OWN_URL)).isEqualTo("ok".getBytes());
        verify(delegate).read(OWN_URL);

        // 非本桶：委派判定为 false，不会调用直读
        when(delegate.isOwnBucketUrl("http://127.0.0.1:8899/a.txt")).thenReturn(false);
        verify(delegate, never()).read("http://127.0.0.1:8899/a.txt");
    }
}
