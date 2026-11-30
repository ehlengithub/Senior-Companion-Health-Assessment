package org.company.nianglin.service.storage;

import lombok.extern.slf4j.Slf4j;
import org.company.nianglin.common.ResultCode;
import org.company.nianglin.config.FileStorageProperties;
import org.company.nianglin.exception.BusinessException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;

/**
 * 本地磁盘对象存储（开发 / 测试 / CI）。
 *
 * <p>落盘布局与历史一致：{@code {upload-dir}/{yyyyMM}/{uuid}.{ext}}，
 * 由 {@code WebMvcConfig} 映射到 {@code /uploads/**} 静态直出。
 * 之所以保留这条路径：单测与 E2E 不该依赖外网，本地起服务也不该被 AK/SK 挡住。</p>
 *
 * <p>⚠️ 本地实现<b>没有</b>签名 URL —— 它直接由 Spring 静态资源处理器供给，
 * 证件类仍由 {@code UploadAccessGuardFilter} 拦截（判据与存储后端无关，
 * 都是「{@code sys_file} 里登记为 COMPANION_CERT 就拒」）。</p>
 *
 * @author 银龄伴诊团队
 * @since V3.8 · ADR-0024
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "nianglin.file.provider", havingValue = "local")
public class LocalObjectStore implements ObjectStore {

    private final Path root;

    public LocalObjectStore(FileStorageProperties properties) {
        this.root = Paths.get(properties.getUploadDir()).toAbsolutePath().normalize();
    }

    @Override
    public void put(String objectKey, InputStream in, long length, String contentType) {
        Path target = resolve(objectKey);
        try {
            // 目录必须先于输出流创建：newOutputStream 不会自动建父目录，
            // 每月首个文件就会因月份目录不存在而失败
            Files.createDirectories(target.getParent());
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            log.error("本地落盘失败 | objectKey={} | {}", objectKey, e.getMessage());
            throw new BusinessException(ResultCode.SYSTEM_ERROR, "文件保存失败，请稍后重试");
        }
    }

    @Override
    public ObjectContent open(String objectKey) {
        Path target = resolve(objectKey);
        if (!Files.exists(target)) {
            throw new BusinessException(ResultCode.NOT_FOUND, "文件已不存在");
        }
        try {
            long length;
            try {
                length = Files.size(target);
            } catch (IOException ignored) {
                length = -1L;
            }
            return new ObjectContent(Files.newInputStream(target),
                    Files.probeContentType(target), length);
        } catch (IOException e) {
            log.error("本地读取失败 | objectKey={} | {}", objectKey, e.getMessage());
            throw new BusinessException(ResultCode.SYSTEM_ERROR, "文件读取失败，请稍后重试");
        }
    }

    @Override
    public boolean exists(String objectKey) {
        return Files.exists(resolve(objectKey));
    }

    @Override
    public void delete(String objectKey) {
        try {
            Files.deleteIfExists(resolve(objectKey));
        } catch (IOException e) {
            log.warn("本地删除失败（忽略） | objectKey={} | {}", objectKey, e.getMessage());
        }
    }

    /**
     * key → 磁盘路径，并<b>在解析后复核仍在根目录之内</b>。
     *
     * <p>key 由服务端用 UUID 生成，本不该含 {@code ..}；这里再拦一次是因为
     * 「不变量靠调用方守」这种约定，总会在某次重构里悄悄失效。</p>
     */
    private Path resolve(String objectKey) {
        Path target = root.resolve(objectKey).normalize();
        if (!target.startsWith(root)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "非法的文件路径");
        }
        return target;
    }
}
