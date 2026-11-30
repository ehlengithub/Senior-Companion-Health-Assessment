package org.company.nianglin.config;

import jakarta.annotation.PostConstruct;
import lombok.Data;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * 附件存储配置（前缀 {@code nianglin.file}，V3.8 · ADR-0024）。
 *
 * <h3>为什么 provider 放在共享配置里、默认值却是 oss</h3>
 *
 * <p>默认 {@code oss} 是刻意的 <b>fail-fast</b>：生产漏配 {@code OSS_ACCESS_KEY_ID} /
 * {@code OSS_ACCESS_KEY_SECRET} 时进程直接起不来，而不是「静默回落本地磁盘」——
 * 后者会让一次漏配变成「上线一周后才发现用户的打卡照片躺在容器里、重建即丢」。
 * 单测 / CI 由 {@code pom.xml} 的 surefire 显式钉回 {@code local}（见那里的注释）。</p>
 *
 * <p>凭证只允许来自环境变量（{@code OSS_ACCESS_KEY_ID} / {@code OSS_ACCESS_KEY_SECRET}），
 * <b>任何真实密钥都不得入库</b>。日志只打 endpoint / bucket / provider，<b>不打 AK / SK</b>。</p>
 *
 * @author 银龄伴诊团队
 * @since V3.8 · ADR-0024
 */
@Slf4j
@Data
@Component
@ConfigurationProperties(prefix = "nianglin.file")
public class FileStorageProperties {

    /** 本地磁盘存储（开发 / 测试 / CI） */
    public static final String PROVIDER_LOCAL = "local";
    /** 阿里云 OSS（生产 / 本机联调） */
    public static final String PROVIDER_OSS = "oss";

    /**
     * 存储后端：{@code local}（磁盘）/ {@code oss}（阿里云 OSS）。
     *
     * <p>取值只能来自 {@code application.yml} 的 {@code ${FILE_STORAGE_PROVIDER:oss}}
     * 或 surefire 的系统属性覆盖，不提供其它入口。</p>
     */
    private String provider = PROVIDER_OSS;

    /**
     * 本地存储根目录（仅 {@code provider=local} 生效）。
     *
     * <p>⚠️ 生产若真要用本地磁盘，务必指到独立数据盘，不要放在应用部署目录里
     * （重新部署会连文件一起清掉）。</p>
     */
    private String uploadDir = "./uploads";

    /** 阿里云 OSS 参数（仅 {@code provider=oss} 生效） */
    private Oss oss = new Oss();

    @PostConstruct
    public void validate() {
        String normalized = provider == null ? "" : provider.trim().toLowerCase();
        if (!PROVIDER_LOCAL.equals(normalized) && !PROVIDER_OSS.equals(normalized)) {
            throw new IllegalStateException(
                    "nianglin.file.provider 仅支持 local / oss，当前为：" + provider
                            + "。请检查 application.yml 或环境变量 FILE_STORAGE_PROVIDER。");
        }
        provider = normalized;
        if (PROVIDER_LOCAL.equals(normalized)) {
            if (uploadDir == null || uploadDir.isBlank()) {
                throw new IllegalStateException("nianglin.file.upload-dir 不能为空。");
            }
            log.info("附件存储已加载 | provider=local | uploadDir={}", uploadDir);
            return;
        }
        requireText(oss.getEndpoint(), "nianglin.file.oss.endpoint（环境变量 OSS_ENDPOINT）");
        requireText(oss.getBucket(), "nianglin.file.oss.bucket（环境变量 OSS_BUCKET）");
        requireText(oss.getAccessKeyId(), "nianglin.file.oss.access-key-id（环境变量 OSS_ACCESS_KEY_ID）");
        requireText(oss.getAccessKeySecret(),
                "nianglin.file.oss.access-key-secret（环境变量 OSS_ACCESS_KEY_SECRET）");
        if (oss.getSignedUrlTtlSeconds() < 60 || oss.getSignedUrlTtlSeconds() > 86_400) {
            throw new IllegalStateException(
                    "nianglin.file.oss.signed-url-ttl-seconds 必须在 60–86400 秒之间（签名链接的有效期）。");
        }
        if (oss.getConnectionTimeoutMs() < 100 || oss.getSocketTimeoutMs() < 100) {
            throw new IllegalStateException(
                    "nianglin.file.oss 超时配置不合法（connection-timeout-ms / socket-timeout-ms 必须 ≥ 100）。");
        }
        log.info("附件存储已加载 | provider=oss | endpoint={} | bucket={} | signedUrlTtl={}s",
                oss.getEndpoint(), oss.getBucket(), oss.getSignedUrlTtlSeconds());
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException(
                    "nianglin.file.provider=oss 时必须配置 " + name + "；未配置将拒绝启动，不静默降级为本地磁盘。");
        }
    }

    /** 阿里云 OSS 参数 */
    @Data
    public static class Oss {

        /**
         * OSS 访问域名（含协议），如 {@code https://oss-cn-beijing.aliyuncs.com}。
         *
         * <p>部署在阿里云同地域 ECS 上时可换成内网域名（{@code oss-cn-beijing-internal.aliyuncs.com}）省流量，
         * 但<b>签名链接必须用外网域名</b> —— 内网域名浏览器打不开。</p>
         */
        private String endpoint;

        /** Bucket 名称，如 {@code yinlinbanzhen} */
        private String bucket;

        /** 阿里云 AccessKeyId（环境变量 OSS_ACCESS_KEY_ID） */
        private String accessKeyId;

        /** 阿里云 AccessKeySecret（环境变量 OSS_ACCESS_KEY_SECRET） */
        private String accessKeySecret;

        /**
         * 签名链接有效期（秒），默认 600。
         *
         * <p>对象一律 {@code private}（含头像、打卡照片、聊天媒体），对外只发短期签名地址，
         * 因此这个值同时是「一个泄露出去的图片链接能用多久」的上限。</p>
         */
        private int signedUrlTtlSeconds = 600;

        /** 建连超时（毫秒） */
        private int connectionTimeoutMs = 3_000;

        /** 读写超时（毫秒）：50MB 聊天视频留足余量 */
        private int socketTimeoutMs = 60_000;

        /** 连接池上限（并发上传 / 预览用） */
        private int maxConnections = 64;
    }
}
