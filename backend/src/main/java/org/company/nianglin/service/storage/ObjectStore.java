package org.company.nianglin.service.storage;

import org.company.nianglin.service.storage.ObjectStore.ObjectContent;

import java.io.InputStream;

/**
 * 对象存储的读写口子（V3.8 · ADR-0024）。
 *
 * <h3>为什么要有这一层</h3>
 *
 * <p>{@code FileStorageServiceImpl} 关心的是「文件头判型 / UUID 重命名 / 落 {@code sys_file}」
 * 这些<b>与存储介质无关</b>的事；「字节到底放哪」只有两个动作：写一个对象、读一个对象。
 * 把这两个动作抽成接口后，本地磁盘与阿里云 OSS 只是两个实现，业务代码一行 {@code Path}
 * 都不再关心 —— 在此之前 {@code loadCert} 直接把 {@code java.nio.file.Path} 传到控制器，
 * 换成对象存储时那条链路是<b>必须改</b>的。</p>
 *
 * <h3>对象 key 的口径</h3>
 *
 * <p>两种实现的 key 完全一致：{@code {yyyyMM}/{uuid}.{ext}}，与 {@code /uploads/} 前缀拼起来
 * 就是对外 URL（{{@code UploadPathLayout}} 是唯一真源）。这样切换存储后端时
 * 历史 {@code sys_file.url} 仍然有效，前端与 E2E 无需任何改动。</p>
 *
 * @author 银龄伴诊团队
 * @since V3.8 · ADR-0024
 */
public interface ObjectStore {

    /**
     * 写一个对象。
     *
     * <p>调用方保证 {@code length} 与流里的字节数一致（OSS 需要 Content-Length 才能单次 PUT）。</p>
     *
     * @param objectKey   对象键，形如 {@code 202611/9f8e7d6c.jpg}
     * @param in          内容流（由调用方负责关闭）
     * @param length      字节数
     * @param contentType 按文件头判定的真实 MIME（不信任前端）
     */
    void put(String objectKey, InputStream in, long length, String contentType);

    /**
     * 读一个对象。
     *
     * @param objectKey 对象键，形如 {@code 202611/9f8e7d6c.jpg}
     * @return 内容流与元数据；<b>调用方负责关闭 {@link ObjectContent#stream()}</b>
     */
    ObjectContent open(String objectKey);

    /**
     * 对象是否存在。
     *
     * @param objectKey 对象键
     * @return 存在返回 {@code true}
     */
    boolean exists(String objectKey);

    /**
     * 删除一个对象（补偿失败 / 运维手工清理用；不存在不报错）。
     *
     * @param objectKey 对象键
     */
    void delete(String objectKey);

    /**
     * 生成对象的短期直读地址（{@code GET /uploads/**} 的 302 目标）。
     *
     * <p>返回 {@code null} 表示<b>该后端不需要跳转</b> —— 本地磁盘由 Spring 静态资源
     * 处理器直接供给，加一跳只会白白多一次往返。</p>
     *
     * @param objectKey 对象键，形如 {@code 202611/9f8e7d6c.jpg}
     * @return 带签名的绝对地址；{@code null} 表示由本服务直接供给
     */
    default String presignedUrl(String objectKey) {
        return null;
    }

    /**
     * 对象内容 + 元数据。
     *
     * <p>{@code length} 为 {@code -1} 表示「未知」（本地磁盘实现拿不到 size 时不猜）。
     * OSS 私密对象一律有真实 Content-Length，因此 {@code GET /api/file/cert} 仍能给出准确的
     * {@code Content-Length} 响应头。</p>
     *
     * @param stream      内容流
     * @param contentType 存储时写入的 MIME
     * @param length      字节数，{@code -1} 表示未知
     */
    record ObjectContent(InputStream stream, String contentType, long length) {
    }
}
