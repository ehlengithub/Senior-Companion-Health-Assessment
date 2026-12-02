package org.company.nianglin.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.annotation.Version;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.EqualsAndHashCode;
import org.company.nianglin.common.BaseEntity;
import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * CompanionOrder —— 对应表 {@code companion_order}。
 *
 * <p>陪诊订单主表</p>
 *
 * <p>主键与审计字段（id / createTime / updateTime / deleted）继承自 {@link BaseEntity}。</p>
 *
 * <p>⚠️ 本类为持久化实体，禁止直接作为接口返回值；对外统一转 VO，
 * 避免密码、身份证号、完整手机号等敏感字段外泄。</p>
 *
 * @since M1
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("companion_order")
public class CompanionOrder extends BaseEntity {

    /**
     * 订单号，格式 NL + yyyyMMdd + 6 位序列，如 NL20260915000001
     */
    @Schema(description = "订单号，格式 NL + yyyyMMdd + 6 位序列，如 NL20260915000001")
    private String orderNo;

    /**
     * 下单家属用户 ID
     */
    @Schema(description = "下单家属用户 ID")
    private Long familyId;

    /**
     * 就诊老人档案 ID
     */
    @Schema(description = "就诊老人档案 ID")
    private Long elderId;

    /**
     * 下单时的服务商品 SKU ID（ADR-0025）。
     *
     * <p>关联 {@code service_sku.id}，但<b>不是</b>价格真源 —— 价格已快照进 {@link #fee}。
     * 管理员日后改 SKU 价格不影响本单金额。历史订单（V19 之前）中已终态的由迁移回填为
     * 1（ESCORT），在途单保留 NULL 以走「到院 + 完成」的旧完结口径。</p>
     */
    @Schema(description = "下单时的服务商品 SKU ID（ADR-0025）")
    private Long serviceSkuId;

    /**
     * 服务类型快照（SKU 编码），如 ESCORT / PICKUP_MEDICINE。
     *
     * <p>冗余存 code 而不是只靠 {@link #serviceSkuId} 反查：SKU 行可能被停用或改码，
     * 而「这一单当时是什么服务」必须永远答得出来。改写时必须同时改
     * {@code docs/api/03-order.md} §二·补二 的 SKU 表。</p>
     */
    @Schema(description = "服务类型快照（SKU 编码），如 ESCORT / PICKUP_MEDICINE")
    private String serviceType;

    /**
     * 接单陪诊员用户 ID，未接单为 NULL
     */
    @Schema(description = "接单陪诊员用户 ID，未接单为 NULL")
    private Long companionId;

    /**
     * 医院名称（ADR-0025 起可空：代办类中的「代送资料」没有医院）
     */
    @Schema(description = "医院名称；代送资料类订单可为 NULL")
    private String hospital;

    /**
     * 就诊科室（ADR-0025 起可空：代办类没有「就诊科室」这一说）
     */
    @Schema(description = "就诊科室；代办类为 NULL")
    private String department;

    /**
     * 就诊时间，必须晚于下单时间
     */
    @Schema(description = "就诊时间，必须晚于下单时间")
    private LocalDateTime visitTime;

    /**
     * 医院地址（**文字地址，一期不做地图导航**）
     */
    @Schema(description = "医院地址（**文字地址，一期不做地图导航**）")
    private String address;

    /**
     * 订单地址经度，用于打卡距离校验（不渲染地图）
     */
    @Schema(description = "订单地址经度，用于打卡距离校验（不渲染地图）")
    private BigDecimal longitude;

    /**
     * 订单地址纬度
     */
    @Schema(description = "订单地址纬度")
    private BigDecimal latitude;

    /**
     * 家属备注（如「老人听力不好，请大声沟通」）
     */
    @Schema(description = "家属备注（如「老人听力不好，请大声沟通」）")
    private String remark;

    /**
     * 订单状态：PENDING-待接单 / ACCEPTED-已接单 / IN_SERVICE-服务中 / COMPLETED-已完成 / REVIEWED-已评价 / CANCELLED-已取消
     */
    @Schema(description = "订单状态：PENDING-待接单 / ACCEPTED-已接单 / IN_SERVICE-服务中 / COMPLETED-已完成 / REVIEWED-已评价 / CANCELLED-已取消")
    private String status;

    /**
     * 服务费（元），一期不做在线支付，仅线上记账 + 线下结算
     */
    @Schema(description = "服务费（元），一期不做在线支付，仅线上记账 + 线下结算")
    private BigDecimal fee;

    /**
     * 实际结算金额（线下结算回填）
     */
    @Schema(description = "实际结算金额（线下结算回填）")
    private BigDecimal actualFee;

    /**
     * 结算状态：UNPAID-未结算 / SETTLED-已结算
     */
    @Schema(description = "结算状态：UNPAID-未结算 / SETTLED-已结算")
    private String paymentStatus;

    /**
     * 服务小结（**只记录过程，禁止出现诊断与用药建议**）
     */
    @Schema(description = "服务小结（**只记录过程，禁止出现诊断与用药建议**）")
    private String serviceSummary;

    /**
     * 服务现场/取药凭证照片 URL 数组
     */
    @Schema(description = "服务现场/取药凭证照片 URL 数组")
    private String servicePhotos;

    /**
     * 接单时间
     */
    @Schema(description = "接单时间")
    private LocalDateTime acceptTime;

    /**
     * 开始服务时间
     */
    @Schema(description = "开始服务时间")
    private LocalDateTime startTime;

    /**
     * 完成时间
     */
    @Schema(description = "完成时间")
    private LocalDateTime finishTime;

    /**
     * 取消时间
     */
    @Schema(description = "取消时间")
    private LocalDateTime cancelTime;

    /**
     * 取消/纠纷原因
     */
    @Schema(description = "取消/纠纷原因")
    private String cancelReason;

    /**
     * 取消操作人用户 ID
     */
    @Schema(description = "取消操作人用户 ID")
    private Long cancelBy;

    /**
     * 仲裁判定对服务方不利（对陪诊员计违规）：0-否 1-是。
     *
     * <p><b>语义在 closure-2026-11 · P1-3 定死</b>：这一列<b>不是</b>「是否经过仲裁」，
     * 而是「这次仲裁判了陪诊员有责」。旧列注释写的是「是否被管理员强制处理」，
     * 那会被后人读成「这单走没走过仲裁流程」——
     * 两者完全不同，且仲裁「发生过」这件事另有地方记（{@code order_status_log} + 订单 remark）。</p>
     *
     * <p>违规次数不单独存列，从订单行聚合
     * （{@code COUNT(*) WHERE companion_id = ? AND arbitrate_flag = 1}），
     * 避免计数列与订单行双写不一致。</p>
     */
    @Schema(description = "仲裁判定对服务方不利（对陪诊员计违规）：0-否 1-是（不是「是否经过仲裁」）")
    private Integer arbitrateFlag;

    /**
     * 仲裁判定需退费给家属：0-否 1-是。
     *
     * <p>退费只是<b>线下执行的记账线索</b> —— 一期不做在线支付（计划书合规与隐私说明），
     * 平台不发起任何资金操作，只把「该退」这件事记成订单行上的事实，
     * 结算台账据此对账，避免漏退。</p>
     */
    @Schema(description = "仲裁判定需退费给家属：0-否 1-是（线下执行）")
    private Integer refundFlag;

    /**
     * 管理员纠纷处理结果说明
     */
    @Schema(description = "管理员纠纷处理结果说明")
    private String arbitrateResult;

    /**
     * 乐观锁版本号（**接单防超卖**，MyBatis-Plus @Version）
     */
    @Version
    @Schema(description = "乐观锁版本号（**接单防超卖**，MyBatis-Plus @Version）")
    private Integer version;

    @Schema(description = "fulfillment_risk")
    private String fulfillmentRisk;

    @Schema(description = "urge_count")
    private Integer urgeCount;

    @Schema(description = "last_urge_at")
    private LocalDateTime lastUrgeAt;

    /**
     * 订单服务区域码（V3.4 结构化改造）：{@code <CITY>_<DISTRICT>}
     *
     * <p>由订单地址的区县文本 backfill 而来；映射不上时为空，
     * 该维度按「无数据」处理（记 0 并标注），<b>不猜</b>。</p>
     */
    @Schema(description = "订单服务区域码（<CITY>_<DISTRICT>），V3.4 新增")
    private String serviceRegionCode;

}
