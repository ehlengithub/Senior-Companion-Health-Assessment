package org.company.nianglin.controller.common;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.company.nianglin.constant.UploadPathLayout;
import org.company.nianglin.service.storage.ObjectStore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.io.IOException;

/**
 * {@code /uploads/**} 的 302 跳转：把相对 URL 换成阿里云 OSS 的短期签名地址
 * （V3.8 · ADR-0024，仅在 {@code nianglin.file.provider=oss} 时注册）。
 *
 * <h3>为什么要多这一跳</h3>
 *
 * <p>对象一律 {@code private}（含头像、打卡照片、聊天媒体 —— 它们同样含姓名、住址、
 * 身体状态）。前端仍然拿 {@code /uploads/{yyyyMM}/{uuid}.ext} 这个相对地址渲染
 * {@code <img>}，后端把它换成 {@code signed-url-ttl-seconds} 内有效的签名地址再 302：</p>
 * <ul>
 *   <li>URL 泄露的窗口从「永久」缩到「一个有效期」；</li>
 *   <li>前端、E2E、历史 {@code sys_file.url} <b>零改动</b>；</li>
 *   <li>切换存储后端（local ↔ oss）不需要改任何调用方。</li>
 * </ul>
 *
 * <h3>为什么这个 bean 是条件注册的</h3>
 *
 * <p>{@code /uploads/**} 在 {@code local} 模式下由
 * {@code WebMvcConfig#addResourceHandlers} 的静态资源处理器直接供给。
 * {@code @RequestMapping} 的优先级<b>高于</b>静态资源处理器，所以如果这个控制器无条件注册，
 * 本地模式（单测 / E2E / 没配 AK 的开发机）下所有图片请求都会打到它、拿到 404。
 * 因此按 provider 条件注册：加了 {@code local} 就完全不注册，静态映射原样生效。</p>
 *
 * <h3>与 UploadAccessGuardFilter 的分工</h3>
 *
 * <p>证件（{@code COMPANION_CERT}）的直连拦截发生在过滤器里（{@code 403}），
 * <b>轮不到这里</b>；能走到本控制器的只有头像 / 打卡照片 / 聊天媒体 / 反馈截图。
 * 所以这里不需要再做一次「是不是证件」的判定 —— 判定只有一处，就是那个过滤器。</p>
 *
 * @author 银龄伴诊团队
 * @since V3.8 · ADR-0024
 */
@Slf4j
@Controller
@RequestMapping("/uploads")
@RequiredArgsConstructor
@ConditionalOnProperty(name = "nianglin.file.provider", havingValue = "oss", matchIfMissing = true)
public class UploadRedirectController {

    private final ObjectStore objectStore;

    /**
     * 302 到短期签名地址。
     *
     * <p>用 {@code Cache-Control: private, max-age=300} 让浏览器复用 5 分钟：
     * 一个页面里重复出现的头像不会每次都打一次 302。不给更长的 {@code max-age} 是因为
     * 对象虽不可变（UUID 命名），但<b>签名会过期</b> —— 浏览器把 302 目标缓存太久，
     * 下次会拿着过期签名去请求 OSS 并得到 {@code 403 SignatureDoesNotMatch}。</p>
     */
    @GetMapping("/**")
    public void redirectToStore(HttpServletRequest request, HttpServletResponse response) throws IOException {
        String uri = request.getRequestURI();
        String objectKey = UploadPathLayout.objectKeyOfUrl(uri);
        String signedUrl = objectKey == null ? null : objectStore.presignedUrl(objectKey);
        if (signedUrl == null) {
            // 在 oss 模式下拿不到签名地址 = 当前存储后端不支持签名（配置错位），
            // 与其把密钥细节吐给浏览器，不如直接 404，让日志里那条 warn 说话
            log.warn("上传路径无法生成签名地址 | uri={} | provider={}",
                    uri, objectStore.getClass().getSimpleName());
            response.sendError(HttpServletResponse.SC_NOT_FOUND);
            return;
        }
        response.setStatus(HttpServletResponse.SC_FOUND);
        response.setHeader("Location", signedUrl);
        response.setHeader("Cache-Control", "private, max-age=300");
        // 目标在 Location 里；响应本身不带内容，禁止 MIME 嗅探
        response.setHeader("X-Content-Type-Options", "nosniff");
    }
}
