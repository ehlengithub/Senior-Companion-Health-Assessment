package org.company.nianglin.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.company.nianglin.common.ResultCode;
import org.company.nianglin.constant.FileBizType;
import org.company.nianglin.constant.UploadPathLayout;
import org.company.nianglin.entity.SysFile;
import org.company.nianglin.exception.BusinessException;
import org.company.nianglin.mapper.SysFileMapper;
import org.company.nianglin.service.FileStorageService;
import org.company.nianglin.service.storage.ObjectStore;
import org.company.nianglin.vo.FileUploadVO;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDateTime;
import java.util.Objects;
import java.util.UUID;

/**
 * 附件存储实现。
 *
 * <h3>类型判定只看文件头</h3>
 *
 * <p>前端传来的 {@code Content-Type} 与文件扩展名都是<b>客户端说了算</b>的：
 * 把 {@code shell.jsp} 改名成 {@code a.jpg} 就能过扩展名白名单，
 * 把 {@code Content-Type} 写成 {@code image/jpeg} 更是 curl 一行的事。
 * 只认前几个字节的 magic number —— 那才是「这个文件究竟是什么」的物理证据。
 * mp4 判据是 offset 4 起的 {@code ftyp} box（isom/mp42/MSNV 等 brand 全放行）。</p>
 *
 * <h3>文件名一律 UUID</h3>
 *
 * <p>原始文件名有两个问题：可以含 {@code ../} 造成路径穿越，
 * 也可以在多人同时上传时互相覆盖。UUID 重命名一次解决两个，
 * 原始名只作为 {@code origin_name} 记录下来供人工核对。</p>
 *
 * <h3>分级限额与流式写入（M13，ADR-0011 / V3.8，ADR-0024）</h3>
 *
 * <p>servlet {@code max-file-size} 全局提到 50MB（服务聊天媒体）后，代码层按
 * bizType 分级守住原防线：{@code CHAT ≤ 50MB}，其余一律 {@code ≤ 10MB}。</p>
 *
 * <p>50MB 的文件<b>不允许 {@code getBytes()} 整体读进堆</b>：先从流里读前 12 字节
 * 判型，再把「头部 12 字节 + 剩余内容」按顺序拼成一条流交给
 * {@link ObjectStore#put}，堆上任何时刻只有 12 字节的头部缓冲。
 * 之所以不落本地临时文件再上传：那会多一份磁盘 IO，还要在每个退出路径上删临时文件。</p>
 *
 * @author 银龄伴诊团队
 * @since M5
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FileStorageServiceImpl implements FileStorageService {

    /** 识别文件头所需的最少字节数（WebP 需要看到第 12 字节） */
    private static final int MIN_HEADER_BYTES = 12;
    /** 非聊天业务的单文件上限（servlet 提额后由代码守住的 10MB 防线） */
    private static final long DEFAULT_MAX_BYTES = 10L * 1024 * 1024;

    /** 聊天媒体（bizType=CHAT）的单文件上限（ADR-0011 决策 D4） */
    private static final long CHAT_MAX_BYTES = 50L * 1024 * 1024;

    private final SysFileMapper sysFileMapper;
    private final ObjectStore objectStore;

    @Override
    public FileUploadVO store(MultipartFile file, String bizType, Long bizId, Long uploaderId) {
        if (file == null || file.isEmpty()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请选择要上传的文件");
        }
        checkSizeLimit(file.getSize(), bizType);

        String ext;
        String monthDir;
        String storedName;
        String objectKey;
        // 判型与写入必须共用同一条流：只读前 12 字节识别类型，随后从消费点续传。
        // 不能判型后再 file.getInputStream() 开第二条 —— 部分实现会从头再读，
        // 头部 12 字节就会在落库对象里重复出现（文件损坏）。
        try (InputStream in = file.getInputStream()) {
            byte[] header = in.readNBytes(MIN_HEADER_BYTES);
            ext = detectExtension(header);
            // 类型闸门分三档：
            //   1) 非 CHAT 不收 mp4（聊天媒体专用通道）；
            //   2) FEEDBACK 只收图片 —— 产品反馈截图是「说明问题用的插图」，
            //      页面用 <img> 直连渲染，pdf 收进来只会得到一张破图
            //      （docs/api/15-product-feedback.md §一 的「jpg/png/webp」口径）；
            //   3) 其余非 CHAT 业务（证件 / 头像 / 投诉证据）沿用 application/pdf。
            if (ext == null
                    || ("mp4".equals(ext) && FileBizType.of(bizType) != FileBizType.CHAT)
                    || ("pdf".equals(ext) && FileBizType.of(bizType) == FileBizType.FEEDBACK)) {
                throw new BusinessException(ResultCode.PARAM_ERROR,
                        "文件类型不允许（mp4 仅限订单聊天；产品反馈截图仅支持 jpg/png/webp）");
            }
            monthDir = UploadPathLayout.monthDir(LocalDateTime.now());
            storedName = UUID.randomUUID().toString().replace("-", "") + "." + ext;
            objectKey = UploadPathLayout.objectKey(monthDir, storedName);
            // 头部已消费，剩余内容要从消费点续传：把两者首尾相接交给存储层，
            // 堆上只多出 12 字节（见类注释「分级限额与流式写入」）
            objectStore.put(objectKey, new java.io.SequenceInputStream(new java.io.ByteArrayInputStream(header), in),
                    file.getSize(), contentTypeOf(ext));
        } catch (IOException e) {
            log.error("文件读取失败 | objectKey={} | {}", objectKeyOrNull(file), e.getMessage());
            throw new BusinessException(ResultCode.SYSTEM_ERROR, "文件保存失败，请稍后重试");
        }

        SysFile record = new SysFile();
        record.setFileId("f_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        record.setOriginName(clearable(file.getOriginalFilename()));
        record.setStoredName(storedName);
        record.setUrl(UploadPathLayout.url(monthDir, storedName));
        // 登记表里存「对象键」而不是磁盘绝对路径：换存储后端后这个值仍然有意义
        // （历史行仍是 ./uploads/202609/x.jpg 形态，只有 loadCert 的读取路径会用到它，
        //   而那条路径已改为「按登记行反查 URL 再取流」，不再解析这个字段的目录语义）
        record.setStorePath(objectKey);
        record.setSize(file.getSize());
        record.setExt(ext);
        record.setContentType(file.getContentType());
        record.setBizType(bizType);
        record.setBizId(bizId);
        record.setUploaderId(uploaderId);
        sysFileMapper.insert(record);

        log.info("文件已上传 | bizType={} | bizId={} | size={} | ext={}", bizType, bizId, file.getSize(), ext);
        return FileUploadVO.of(record);
    }

    @Override
    public CertContent loadCert(String url, Long requesterId, boolean isAdmin) {
        if (url == null || !url.startsWith(UploadPathLayout.URL_PREFIX)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "证件地址不合法");
        }
        SysFile file = sysFileMapper.selectOne(new LambdaQueryWrapper<SysFile>()
                .eq(SysFile::getUrl, url)
                .last("limit 1"));
        if (file == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "证件不存在");
        }
        // 只有资质证件走受控端点；头像 / 打卡照片 / 聊天媒体仍由 /uploads 直连
        if (!FileBizType.COMPANION_CERT.name().equals(file.getBizType())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "该文件不属于受控证件");
        }
        // 授权口径：上传人本人或管理员（资质审核需要查看证件），其余一律拒绝
        if (!isAdmin && !Objects.equals(requesterId, file.getUploaderId())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "无权查看该证件");
        }
        ObjectStore.ObjectContent content = objectStore.open(objectKeyOf(file));
        String contentType = file.getContentType() == null ? content.contentType() : file.getContentType();
        if (contentType == null || contentType.isBlank()) {
            contentType = "application/octet-stream";
        }
        String originName = file.getOriginName() == null ? file.getStoredName() : file.getOriginName();
        log.info("受控读取证件 | fileId={} | requesterId={} | admin={}", file.getFileId(), requesterId, isAdmin);
        return new CertContent(content.stream(), contentType, content.length(), originName);
    }

    /**
     * 从登记行还原对象键。
     *
     * <p>V3.8 起新行 {@code store_path} 直接就是对象键（{@code 202611/x.jpg}）；
     * 历史行是磁盘相对路径（{@code ./uploads/202611/x.jpg} 或绝对路径）。
     * 这里把两种形态都归一化成对象键，<b>历史证件不需要数据迁移</b>。</p>
     */
    static String objectKeyOf(SysFile file) {
        String monthDir = UploadPathLayout.monthDirOf(file.getUrl());
        String storedName = file.getStoredName();
        if (monthDir != null && storedName != null) {
            return UploadPathLayout.objectKey(monthDir, storedName);
        }
        // 兜底：URL 形状不合布局（极老的数据），退回 store_path 的最后两段
        String storePath = file.getStorePath() == null ? "" : file.getStorePath().replace('\\', '/');
        int slash = storePath.lastIndexOf('/');
        int prev = slash <= 0 ? -1 : storePath.lastIndexOf('/', slash - 1);
        return prev >= 0 ? storePath.substring(prev + 1) : storePath;
    }

    /** 按判型结果给出真实 MIME（不信任前端传来的 Content-Type） */
    static String contentTypeOf(String ext) {
        return switch (ext) {
            case "jpg" -> "image/jpeg";
            case "png" -> "image/png";
            case "webp" -> "image/webp";
            case "pdf" -> "application/pdf";
            case "mp4" -> "video/mp4";
            default -> "application/octet-stream";
        };
    }

    private static String objectKeyOrNull(MultipartFile file) {
        return file == null ? "null" : file.getOriginalFilename();
    }

    /**
     * 按 bizType 分级校验单文件大小。
     *
     * <p>servlet 上限（50MB）只是最后一道闸；非 CHAT 业务的 10MB 防线必须由这里守住，
     * 否则提额会连带放开资质证件 / 投诉证据等场景。bizType 解析不出来
     * （如打卡照片走裸串 {@code CHECKIN}，不在 {@link FileBizType} 白名单里）
     * 一律按默认 10MB 收紧。</p>
     */
    private static void checkSizeLimit(long size, String bizType) {
        boolean chat = FileBizType.of(bizType) == FileBizType.CHAT;
        long max = chat ? CHAT_MAX_BYTES : DEFAULT_MAX_BYTES;
        if (size > max) {
            // 段位纪律（AGENTS.md §2.7）：7xxx 属站内信与订单聊天，非聊天业务超限
            // 不得借用 CHAT_FILE_TOO_LARGE，否则头像 / 证件路径的错误码会带出聊天语义。
            throw new BusinessException(chat ? ResultCode.CHAT_FILE_TOO_LARGE : ResultCode.PARAM_ERROR,
                    chat ? "聊天附件超过 50MB 上限" : "文件超过大小上限（非聊天业务 10MB）");
        }
    }

    /**
     * 按文件头判定真实类型。
     *
     * @return 归一化后的扩展名，无法识别返回 {@code null}
     */
    static String detectExtension(byte[] bytes) {
        if (bytes == null || bytes.length < MIN_HEADER_BYTES) {
            return null;
        }
        // JPEG: FF D8 FF
        if ((bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8 && (bytes[2] & 0xFF) == 0xFF) {
            return "jpg";
        }
        // PNG: 89 50 4E 47
        if ((bytes[0] & 0xFF) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G') {
            return "png";
        }
        // WebP: "RIFF" …… "WEBP"
        if (bytes[0] == 'R' && bytes[1] == 'I' && bytes[2] == 'F' && bytes[3] == 'F'
                && bytes[8] == 'W' && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P') {
            return "webp";
        }
        // PDF: "%PDF"
        if (bytes[0] == '%' && bytes[1] == 'P' && bytes[2] == 'D' && bytes[3] == 'F') {
            return "pdf";
        }
        // MP4: offset 4 起为 "ftyp"（ISO BMFF 容器，isom/mp42/MSNV 等 brand 全放行）
        if (bytes[4] == 'f' && bytes[5] == 't' && bytes[6] == 'y' && bytes[7] == 'p') {
            return "mp4";
        }
        return null;
    }

    private static String clearable(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
