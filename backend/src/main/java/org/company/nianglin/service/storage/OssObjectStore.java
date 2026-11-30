package org.company.nianglin.service.storage;

import com.aliyun.oss.OSS;
import com.aliyun.oss.OSSClientBuilder;
import com.aliyun.oss.model.CannedAccessControlList;
import com.aliyun.oss.model.OSSObject;
import com.aliyun.oss.model.ObjectMetadata;
import com.aliyun.oss.model.PutObjectRequest;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.company.nianglin.common.ResultCode;
import org.company.nianglin.config.FileStorageProperties;
import org.company.nianglin.exception.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.InputStream;

/**
 * 阿里云 OSS 对象存储（V3.8 · ADR-0024，{@code nianglin.file.provider=oss}）。
 *
 * <h3>对象一律 private</h3>
 *
 * <p>Bucket 本身在控制台是「公共读」，但<b>每个对象写入时都显式置
 * {@link CannedAccessControlList#Private}</b>：头像 / 打卡照片 / 聊天媒体里同样有
 * 姓名、住址、身体状态这类信息，公共读等于把它们变成永久可枚举的 CDN 链接
 * （被转发一次就永久泄露，且无法回收）。对外只发 {@code /uploads/{yyyyMM}/{uuid}.ext}
 * 相对地址，由后端 302 到短期签名 URL（{@code ObjectStoreUrlResolver}），
 * 有效期 {@code signed-url-ttl-seconds}。</p>
 *
 * <p>为什么用它自己的 {@code setObjectAcl} 而不是给 {@code PutObjectRequest} 加 header：
 * 对象 ACL 头名（{@code x-oss-object-acl}）属于 SDK 内部常量，硬编码字符串会在 SDK 升级时
 * 静默失效（header 名写错不会报错，只是「ACL 没生效」），而 {@code setObjectAcl} 是公开 API。</p>
 *
 * <h3>失败语义</h3>
 *
 * <p>上传失败一律转 {@link ResultCode#SYSTEM_ERROR}：OSS 的 XML 错误体里可能含
 * Bucket / RequestId 等信息，不适合回给前端；日志只打 {@code RequestId} 与错误码，
 * <b>不打 AK / SK</b>（AK 由 SDK 放在签名里，不进日志）。</p>
 *
 * @author 银龄伴诊团队
 * @since V3.8 · ADR-0024
 */
@Slf4j
@Component
// matchIfMissing = true：配置项缺失时按默认 provider=oss 处理（见 FileStorageProperties 的 fail-fast 说明）。
// 写 false 会让「忘写 provider」变成两个实现都不注册、上传时 NoSuchBeanDefinition。
@ConditionalOnProperty(name = "nianglin.file.provider", havingValue = "oss", matchIfMissing = true)
public class OssObjectStore implements ObjectStore {

    private final FileStorageProperties properties;
    private final String bucket;
    private final OSS client;

    @Autowired
    public OssObjectStore(FileStorageProperties properties) {
        this(properties, OSSClientBuilder.create()
                .endpoint(properties.getOss().getEndpoint())
                .credentialsProvider(new com.aliyun.oss.common.auth.DefaultCredentialProvider(
                        properties.getOss().getAccessKeyId(), properties.getOss().getAccessKeySecret()))
                .clientConfiguration(clientConfiguration(properties.getOss()))
                .build());
    }

    /**
     * 单测专用：直接注入 {@link OSS} 替身，避免单测被逼着连真实 Bucket。
     *
     * <p>包可见即可 —— 生产只走上面那个 public 构造器。</p>
     */
    OssObjectStore(FileStorageProperties properties, OSS client) {
        this.properties = properties;
        this.bucket = properties.getOss().getBucket();
        this.client = client;
        log.info("阿里云 OSS 客户端已初始化 | endpoint={} | bucket={}",
                properties.getOss().getEndpoint(), bucket);
    }

    /**
     * 连接池与超时。抽成静态方法便于单测直接断言（SDK 的配置类不暴露全部 getter）。
     */
    static com.aliyun.oss.ClientBuilderConfiguration clientConfiguration(FileStorageProperties.Oss oss) {
        com.aliyun.oss.ClientBuilderConfiguration config = new com.aliyun.oss.ClientBuilderConfiguration();
        config.setConnectionTimeout(oss.getConnectionTimeoutMs());
        config.setSocketTimeout(oss.getSocketTimeoutMs());
        config.setMaxConnections(oss.getMaxConnections());
        // 不重试由 SDK 兜底（默认 3 次）：上传是幂等 PUT，重试是安全的
        return config;
    }

    @PreDestroy
    public void shutdown() {
        try {
            client.shutdown();
        } catch (RuntimeException e) {
            log.warn("OSS 客户端关闭失败（忽略） | {}", e.getMessage());
        }
    }

    @Override
    public void put(String objectKey, InputStream in, long length, String contentType) {
        ObjectMetadata metadata = new ObjectMetadata();
        metadata.setContentLength(length);
        metadata.setContentType(contentType);
        try {
            client.putObject(new PutObjectRequest(bucket, objectKey, in, metadata));
            // 显式置私有：见类注释「对象一律 private」
            client.setObjectAcl(bucket, objectKey, CannedAccessControlList.Private);
        } catch (RuntimeException e) {
            log.error("OSS 上传失败 | bucket={} | objectKey={} | err={}", bucket, objectKey, describe(e));
            throw new BusinessException(ResultCode.SYSTEM_ERROR, "文件保存失败，请稍后重试");
        }
    }

    @Override
    public ObjectContent open(String objectKey) {
        try {
            OSSObject object = client.getObject(bucket, objectKey);
            ObjectMetadata metadata = object.getObjectMetadata();
            String contentType = metadata == null ? null : metadata.getContentType();
            long length = metadata == null ? -1L : metadata.getContentLength();
            return new ObjectContent(object.getObjectContent(), contentType, length);
        } catch (RuntimeException e) {
            log.warn("OSS 读取失败 | bucket={} | objectKey={} | err={}", bucket, objectKey, describe(e));
            throw new BusinessException(ResultCode.NOT_FOUND, "文件已不存在");
        }
    }

    @Override
    public boolean exists(String objectKey) {
        try {
            return client.doesObjectExist(bucket, objectKey);
        } catch (RuntimeException e) {
            log.warn("OSS 存在性检查失败 | bucket={} | objectKey={} | err={}",
                    bucket, objectKey, describe(e));
            return false;
        }
    }

    @Override
    public void delete(String objectKey) {
        try {
            client.deleteObject(bucket, objectKey);
        } catch (RuntimeException e) {
            log.warn("OSS 删除失败（忽略） | bucket={} | objectKey={} | err={}",
                    bucket, objectKey, describe(e));
        }
    }

    /**
     * 生成对象的短期签名 GET 地址（{@code /uploads/**} 的 302 目标）。
     *
     * @param objectKey   对象键
     * @param ttlSeconds  有效期（秒），由调用方按配置传入
     * @return 带签名的公网 HTTPS 地址
     */
    public String presignedGetUrl(String objectKey, int ttlSeconds) {
        java.util.Date expiration = new java.util.Date(System.currentTimeMillis() + ttlSeconds * 1000L);
        try {
            return client.generatePresignedUrl(bucket, objectKey, expiration).toString();
        } catch (RuntimeException e) {
            log.error("OSS 签名失败 | bucket={} | objectKey={} | err={}", bucket, objectKey, describe(e));
            throw new BusinessException(ResultCode.SYSTEM_ERROR, "文件读取失败，请稍后重试");
        }
    }

    @Override
    public String presignedUrl(String objectKey) {
        return presignedGetUrl(objectKey, signedUrlTtlSeconds());
    }

    /** 签名链接有效期（秒），给控制器用 */
    public int signedUrlTtlSeconds() {
        return properties.getOss().getSignedUrlTtlSeconds();
    }

    /**
     * 只摘错误码与 RequestId，<b>不把整个异常栈打进业务日志</b>。
     *
     * <p>OSS 的错误体里常带 Bucket 内网域名与 AKSK 的签名片段，
     * 拼进日志就等于把「谁能访问哪个桶」写在日志里。</p>
     */
    private static String describe(RuntimeException e) {
        if (e instanceof com.aliyun.oss.OSSException ossEx) {
            return ossEx.getErrorCode() + "/" + ossEx.getRequestId() + " " + ossEx.getErrorMessage();
        }
        return e.getClass().getSimpleName() + ": " + e.getMessage();
    }
}
