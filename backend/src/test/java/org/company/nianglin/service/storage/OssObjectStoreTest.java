package org.company.nianglin.service.storage;

import com.aliyun.oss.OSS;
import com.aliyun.oss.OSSException;
import com.aliyun.oss.model.CannedAccessControlList;
import com.aliyun.oss.model.OSSObject;
import com.aliyun.oss.model.ObjectMetadata;
import com.aliyun.oss.model.PutObjectRequest;
import org.company.nianglin.common.ResultCode;
import org.company.nianglin.config.FileStorageProperties;
import org.company.nianglin.exception.BusinessException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 阿里云 OSS 存储实现的单元行为（V3.8 · ADR-0024）。
 *
 * <p>用 {@link OSS} 替身，<b>不连真实 Bucket</b>：断言的是我们这层代码
 * 「有没有把 private ACL、Content-Length、Content-Type 传下去」，
 * 而不是 SDK 自己会不会发 HTTP（那是 SDK 的事，测试里重复一遍没有价值）。</p>
 *
 * @author 银龄伴诊团队
 * @since V3.8 · ADR-0024
 */
@DisplayName("OSS 存储：private ACL / 元数据透传 / 错误转业务码 / 签名地址")
class OssObjectStoreTest {

    private static final String KEY = "202611/9f8e7d6c5b4a39281706fedcba987654.jpg";

    private final OSS client = mock(OSS.class);
    private FileStorageProperties properties;
    private OssObjectStore store;

    @BeforeEach
    void setUp() {
        properties = new FileStorageProperties();
        properties.setProvider(FileStorageProperties.PROVIDER_OSS);
        properties.getOss().setEndpoint("https://oss-cn-beijing.aliyuncs.com");
        properties.getOss().setBucket("yinlinbanzhen");
        properties.getOss().setAccessKeyId("test-ak");
        properties.getOss().setAccessKeySecret("test-sk");
        properties.getOss().setSignedUrlTtlSeconds(600);
        store = new OssObjectStore(properties, client);
    }

    @Test
    @DisplayName("写入 · 内容 / 长度 / MIME 原样传给 SDK，且写后把对象置为 private")
    void putShouldUploadWithMetadataAndForcePrivateAcl() {
        byte[] bytes = "hello".getBytes(StandardCharsets.UTF_8);
        store.put(KEY, new ByteArrayInputStream(bytes), bytes.length, "image/jpeg");

        ArgumentCaptor<PutObjectRequest> captor = ArgumentCaptor.forClass(PutObjectRequest.class);
        verify(client).putObject(captor.capture());
        PutObjectRequest request = captor.getValue();
        assertEquals("yinlinbanzhen", request.getBucketName());
        assertEquals(KEY, request.getKey());
        assertEquals(bytes.length, request.getMetadata().getContentLength());
        assertEquals("image/jpeg", request.getMetadata().getContentType());

        // 对象级 ACL 必须显式置 private：Bucket 是公共读，靠对象 ACL 兜住
        verify(client).setObjectAcl("yinlinbanzhen", KEY, CannedAccessControlList.Private);
    }

    @Test
    @DisplayName("写入 · SDK 抛 OSSException → 转 SYSTEM_ERROR（不把 Bucket 内网域名 / RequestId 吐给前端）")
    void putShouldTranslateOssException() {
        when(client.putObject(any(PutObjectRequest.class)))
                .thenThrow(new OSSException("InvalidAccessKeyId", "oss-cn-beijing-internal.aliyuncs.com",
                        "req-1", "x-oss", "AK", "policy", "签名不匹配"));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> store.put(KEY, new ByteArrayInputStream(new byte[]{1}), 1L, "image/png"));
        assertEquals(ResultCode.SYSTEM_ERROR.getCode(), ex.getCode());
        // 上传失败就不该再去设 ACL（否则只是又打一次网络）
        verify(client, never()).setObjectAcl(anyString(), anyString(), any());
    }

    @Test
    @DisplayName("读取 · 返回对象流与元数据（Content-Length 供受控证件端点下发响应头）")
    void openShouldReturnStreamAndMetadata() {
        OSSObject object = new OSSObject();
        ObjectMetadata metadata = new ObjectMetadata();
        metadata.setContentType("image/jpeg");
        metadata.setContentLength(4096L);
        object.setObjectContent(new ByteArrayInputStream(new byte[]{1, 2, 3}));
        object.setObjectMetadata(metadata);
        object.setKey(KEY);
        when(client.getObject("yinlinbanzhen", KEY)).thenReturn(object);

        ObjectStore.ObjectContent content = store.open(KEY);

        assertEquals("image/jpeg", content.contentType());
        assertEquals(4096L, content.length());
        assertTrue(content.stream() instanceof InputStream);
    }

    @Test
    @DisplayName("读取 · 对象不存在 → 404（与「不给我看」同语义：不暴露 Bucket 细节）")
    void openShouldTranslateMissingObject() {
        when(client.getObject(anyString(), anyString())).thenThrow(new OSSException("NoSuchKey"));
        BusinessException ex = assertThrows(BusinessException.class, () -> store.open(KEY));
        assertEquals(ResultCode.NOT_FOUND.getCode(), ex.getCode());
    }

    @Test
    @DisplayName("存在性 · SDK 异常按「不存在」处理（失败关闭，不放行）")
    void existsShouldFailClosed() {
        when(client.doesObjectExist(anyString(), anyString())).thenThrow(new OSSException("AccessDenied"));
        assertEquals(false, store.exists(KEY));
    }

    @Test
    @DisplayName("签名 · 生成带有效期的 GET 地址，TTL 取自配置")
    void presignedUrlShouldUseConfiguredTtl() throws Exception {
        when(client.generatePresignedUrl(eq("yinlinbanzhen"), eq(KEY), any(Date.class)))
                .thenReturn(new URL("https://yinlinbanzhen.oss-cn-beijing.aliyuncs.com/" + KEY + "?Signature=x"));

        String url = store.presignedUrl(KEY);

        assertTrue(url.startsWith("https://yinlinbanzhen.oss-cn-beijing.aliyuncs.com/" + KEY));
        ArgumentCaptor<Date> expiration = ArgumentCaptor.forClass(Date.class);
        verify(client).generatePresignedUrl(eq("yinlinbanzhen"), eq(KEY), expiration.capture());
        long ttlMs = expiration.getValue().getTime() - System.currentTimeMillis();
        // 600 秒 ±2 秒的执行抖动
        assertTrue(ttlMs > 590_000L && ttlMs <= 600_000L, "TTL 应为 600 秒，实际 " + ttlMs + "ms");
    }

    @Test
    @DisplayName("配置 · 连接 / 读写超时与连接池上限全部生效（配错只会安静地不好用）")
    void clientConfigurationShouldApplyTimeouts() {
        properties.getOss().setConnectionTimeoutMs(1234);
        properties.getOss().setSocketTimeoutMs(5678);
        properties.getOss().setMaxConnections(7);

        com.aliyun.oss.ClientBuilderConfiguration config =
                OssObjectStore.clientConfiguration(properties.getOss());

        assertEquals(1234, config.getConnectionTimeout());
        assertEquals(5678, config.getSocketTimeout());
        assertEquals(7, config.getMaxConnections());
    }
}
