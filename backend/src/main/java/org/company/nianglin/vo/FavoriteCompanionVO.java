package org.company.nianglin.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.experimental.Accessors;
import org.company.nianglin.constant.AuditStatus;
import org.company.nianglin.constant.FavoriteLevel;
import org.company.nianglin.constant.WorkStatus;
import org.company.nianglin.entity.CompanionProfile;
import org.company.nianglin.util.MaskUtil;

import java.time.LocalDate;

/**
 * 常用陪诊员（V3.9 · {@code affinity} 维度的家属侧视图）。
 *
 * <p>对应 {@code GET /api/user/elder/{elderId}/favorite-companions}
 * （{@code docs/api/02-elder-family.md} §14.1）。</p>
 *
 * <h3>⚠️ 字段口径与「陪诊员公开资料」逐字一致，不因为「是家属自己的名单」就放宽</h3>
 *
 * <p>{@link CompanionProfileVO} 的类注释与 {@code docs/api/02-elder-family.md} §5
 * 都明确写着：公开资料<b>不返回</b>身份证号、联系电话、证件图片 URL。
 * 本 VO 遵循<b>同一份</b>口径 —— 收藏列表不是「更多权限」，而是「同一份公开信息的
 * 一个子集 + 本老人相关的关系信息」。</p>
 *
 * <p>真正需要联系陪诊员时的通道是接单后的订单详情与站内聊天
 * （{@code docs/api/11-order-chat.md}），不是收藏列表。</p>
 *
 * <h3>{@code available} 与 {@code unavailableReason}</h3>
 *
 * <p>不可接单的收藏行<b>保留但不删除</b>，只在界面上灰显并给出原因。
 * 陪诊员休息中随时会切回可接单，健康证过期也是临时状态（补录后即可恢复）——
 * 自动删掉等于家属第二天回来发现名单空了。删除只能由用户显式调用
 * {@code DELETE} 触发（与 ADR-0023「取消不清理下游」同一取舍）。</p>
 *
 * @author 银龄伴诊团队
 * @since V3.9
 */
@Data
@Accessors(chain = true)
@Schema(description = "常用陪诊员（家属侧视图）")
public class FavoriteCompanionVO {

    @Schema(description = "陪诊员用户 ID（注意不是 companion_profile 主键）", example = "301")
    private Long companionId;

    @Schema(description = "**脱敏**姓名（李建军 → 李*军）；不返回全名", example = "李*军")
    private String companionName;

    @Schema(description = "服务区域（与公开资料同口径）", example = "海口市美兰区")
    private String serviceArea;

    @Schema(description = "平均评分，两位小数字符串（避免 JS 浮点误差）", example = "4.80")
    private String score;

    @Schema(description = "该陪诊员累计已完成订单数", example = "37")
    private Integer orderCount;

    /**
     * 该陪诊员<b>服务过本老人</b>几单。
     *
     * <p>口径与匹配引擎的 {@code affinity} 维度<b>同源</b>（不允许两处各算一套）：
     * {@code companion_order} 中 {@code status IN ('COMPLETED','REVIEWED')}
     * <b>且排除</b> {@code arbitrate_flag = 1}（仲裁判陪诊员有责的单）的行数。</p>
     *
     * <p>它同时是本列表最重要的<b>消歧依据</b>：两位同为「李*军」的师傅，
     * 靠服务区域 + 这个单数几乎必然能分开。</p>
     */
    @Schema(description = "服务过该老人的单数（已完成 / 已评价，且排除仲裁判责单）", example = "4")
    private Integer servedThisElderCount;

    @Schema(description = "关系等级：PRIMARY-指定为专属 / FAVORITE-收藏为常用", example = "PRIMARY")
    private String level;

    @Schema(description = "关系等级中文", example = "指定为专属")
    private String levelLabel;

    /**
     * 当前是否可接单。
     *
     * <p>四项条件的与：账号状态 {@code NORMAL}、资质 {@code APPROVED}、
     * 健康证未过期、接单状态 {@code AVAILABLE}。任一不满足即 {@code false}。</p>
     */
    @Schema(description = "当前是否可接单（账号 / 资质 / 健康证 / 接单状态四项同时满足）", example = "true")
    private Boolean available;

    @Schema(description = "不可接单的人话原因；available=true 时为 null",
            example = "该陪诊员当前休息中，暂不接单")
    private String unavailableReason;

    /**
     * 组装一条收藏视图。
     *
     * <p>只吃档案快照 + 两个聚合数，<b>不查库</b> —— 查询在 Service 层批量做完，
     * 避免一页 5 条收藏打 20 次库。</p>
     *
     * @param level               关系等级（可能为 {@code null}，此时标签留空）
     * @param servedThisElderCount 服务过本老人的单数
     * @param accountStatus       账号状态枚举名（{@code NORMAL} / {@code DISABLED}）
     * @param today               今天（健康证判期用；由调用方传入以便测试）
     * @return VO
     */
    public static FavoriteCompanionVO of(CompanionProfile profile, FavoriteLevel level,
                                         int servedThisElderCount, String accountStatus,
                                         LocalDate today) {
        FavoriteCompanionVO vo = new FavoriteCompanionVO()
                .setCompanionId(profile.getUserId())
                // 脱敏：只给家属看「李*军」，绝不返回完整姓名（台账未登记本位置）
                .setCompanionName(MaskUtil.name(profile.getRealName()))
                .setServiceArea(profile.getServiceArea())
                .setScore(profile.getScore() == null
                        ? null
                        : profile.getScore().setScale(2, java.math.RoundingMode.HALF_UP).toPlainString())
                .setOrderCount(profile.getOrderCount() == null ? 0 : profile.getOrderCount())
                .setServedThisElderCount(servedThisElderCount)
                .setLevel(level == null ? null : level.name())
                .setLevelLabel(level == null ? null : level.getLabel());

        // 四项条件按固定顺序取第一条原因：先账号（最根本）、再资质、再证、最后接单状态
        String reason = unavailableReasonOf(profile, accountStatus, today);
        vo.setAvailable(reason == null).setUnavailableReason(reason);
        return vo;
    }

    /**
     * 不可接单的原因；可接单时返回 {@code null}。
     *
     * <p>顺序是刻意的：账号封禁是「这个人整体不可用」，排在资质与健康证之前，
     * 否则一个被封禁的陪诊员会显示「健康证已过期」，把运营引向错误方向。</p>
     */
    private static String unavailableReasonOf(CompanionProfile profile, String accountStatus,
                                              LocalDate today) {
        if (accountStatus != null && !"NORMAL".equals(accountStatus)) {
            return "该陪诊员账号已停用";
        }
        if (AuditStatus.of(profile.getAuditStatus()) != AuditStatus.APPROVED) {
            return "该陪诊员资质未通过审核";
        }
        LocalDate expire = profile.getHealthCertExpire();
        // 到期日为空 = 尚未补录，按放行处理（与 ResultCode#HEALTH_CERT_EXPIRED 的口径一致）
        if (expire != null && today != null && expire.isBefore(today)) {
            return "该陪诊员健康证已过期";
        }
        WorkStatus workStatus = WorkStatus.of(profile.getWorkStatus());
        if (workStatus != null && !workStatus.isAccepting()) {
            return "该陪诊员当前休息中，暂不接单";
        }
        return null;
    }
}
