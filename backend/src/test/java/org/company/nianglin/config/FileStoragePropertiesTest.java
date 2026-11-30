package org.company.nianglin.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * 附件存储配置的启动期校验（V3.8 · ADR-0024）。
 *
 * <p>这些断言守的是同一条纪律：<b>配错必须立刻炸，不能安静地降级</b>。
 * 一次漏配 AK 如果只是「回落到本地磁盘」，症状要到「容器重建、照片全丢」才暴露。</p>
 *
 * @author 银龄伴诊团队
 * @since V3.8 · ADR-0024
 */
@DisplayName("附件存储配置：provider / 凭证 / TTL 的启动期校验")
class FileStoragePropertiesTest {

    private static FileStorageProperties ossProperties() {
        FileStorageProperties properties = new FileStorageProperties();
        properties.setProvider(FileStorageProperties.PROVIDER_OSS);
        properties.getOss().setEndpoint("https://oss-cn-beijing.aliyuncs.com");
        properties.getOss().setBucket("yinlinbanzhen");
        properties.getOss().setAccessKeyId("test-ak");
        properties.getOss().setAccessKeySecret("test-sk");
        return properties;
    }

    @Test
    @DisplayName("local · 不需要任何 OSS 凭证即可启动（单测 / CI / 无 AK 的开发机）")
    void localShouldNotRequireCredentials() {
        FileStorageProperties properties = new FileStorageProperties();
        properties.setProvider(" LOCAL ");
        properties.setUploadDir("./uploads");
        assertDoesNotThrow(properties::validate);
        // 归一化为小写：配置里写 LOCAL 不该变成「未知 provider」
        assertEquals(FileStorageProperties.PROVIDER_LOCAL, properties.getProvider());
    }

    @Test
    @DisplayName("oss · 凭证齐全 → 校验通过")
    void ossWithCredentialsShouldPass() {
        assertDoesNotThrow(ossProperties()::validate);
    }

    @Test
    @DisplayName("oss · 缺 AccessKeySecret → 拒绝启动（不静默降级为本地磁盘）")
    void ossWithoutSecretShouldFailFast() {
        FileStorageProperties properties = ossProperties();
        properties.getOss().setAccessKeySecret("  ");
        IllegalStateException ex = assertThrows(IllegalStateException.class, properties::validate);
        assertEquals(true, ex.getMessage().contains("OSS_ACCESS_KEY_SECRET"));
    }

    @Test
    @DisplayName("oss · 缺 bucket / endpoint → 同样拒绝启动")
    void ossWithoutBucketOrEndpointShouldFailFast() {
        FileStorageProperties withoutBucket = ossProperties();
        withoutBucket.getOss().setBucket(null);
        assertThrows(IllegalStateException.class, withoutBucket::validate);

        FileStorageProperties withoutEndpoint = ossProperties();
        withoutEndpoint.getOss().setEndpoint("");
        assertThrows(IllegalStateException.class, withoutEndpoint::validate);
    }

    @Test
    @DisplayName("oss · 签名有效期越界（59 秒 / 86401 秒）→ 拒绝启动")
    void invalidSignedUrlTtlShouldFail() {
        FileStorageProperties tooShort = ossProperties();
        tooShort.getOss().setSignedUrlTtlSeconds(59);
        assertThrows(IllegalStateException.class, tooShort::validate);

        FileStorageProperties tooLong = ossProperties();
        tooLong.getOss().setSignedUrlTtlSeconds(86_401);
        assertThrows(IllegalStateException.class, tooLong::validate);
    }

    @Test
    @DisplayName("provider 拼错（s3 / osss）→ 拒绝启动，并提示支持的取值")
    void unknownProviderShouldFail() {
        FileStorageProperties properties = ossProperties();
        properties.setProvider("s3");
        IllegalStateException ex = assertThrows(IllegalStateException.class, properties::validate);
        assertEquals(true, ex.getMessage().contains("local / oss"));
    }
}
