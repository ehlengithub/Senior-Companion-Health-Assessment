package org.company.nianglin.entity;

import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * ServiceSku —— 对应表 {@code service_sku}（ADR-0025）。
 *
 * <p>服务商品：价格与履约规则的**唯一真源**。一期 6 条种子：
 * 全程陪诊 / 半程陪同 / 短时陪诊 / 代取报告 / 代取药 / 代送资料。</p>
 *
 * <h3>⚠️ 本类刻意不继承 {@link org.company.nianglin.common.BaseEntity}</h3>
 *
 * <p>两处差别都是刻意的，改动前先读 [ADR-0025](../../../../../../docs/adr/0025-service-sku-packaging.md)：</p>
 *
 * <ol>
 *   <li><b>没有 {@code deleted} 列。</b>{@code BaseEntity} 的 {@code @TableLogic} + 全局
 *       {@code logic-delete-field: deleted} 会让「停用」和「删除」成为两个入口，
 *       而 SKU 一旦被历史订单引用就<b>不能</b>被逻辑删除 ——
 *       {@code companion_order.service_sku_id} 会指向一条查不到的行。
 *       停用统一走 {@link #status}，与 {@code sys_dict} 同构。</li>
 *   <li><b>审计列自己声明。</b>不继承 {@code BaseEntity} 就拿不到 {@code create_time} /
 *       {@code update_time} 的自动填充，所以这两个字段带 {@code @TableField} 的 fill 声明，
 *       语义与 {@code BaseEntity} 完全一致。</li>
 * </ol>
 *
 * <p>⚠️ 本类为持久化实体，禁止直接作为接口返回值；对外统一转 {@code ServiceSkuVO}。</p>
 *
 * @author 银龄伴诊团队
 * @since ADR-0025
 */
@Data
@TableName("service_sku")
public class ServiceSku {

    /** 主键（自增，业务不使用 UUID 主键） */
    @Schema(description = "SKU ID")
    private Long id;

    /** SKU 编码，大写英文，如 ESCORT / PICKUP_MEDICINE */
    @Schema(description = "SKU 编码，大写英文", example = "PICKUP_MEDICINE")
    private String skuCode;

    /** 展示名，如「代取药」 */
    @Schema(description = "展示名", example = "代取药")
    private String name;

    /** 基础价（元），工作日夜间的计价基数 */
    @Schema(description = "基础价（元）", example = "88.00")
    private BigDecimal basePrice;

    /** 夜间或周末加价（元）；代办类为 0.00，即不加价 */
    @Schema(description = "夜间或周末加价（元）；代办类为 0.00", example = "0.00")
    private BigDecimal offHoursExtra;

    /** 参考时长（分钟），仅展示，不参与计价 */
    @Schema(description = "参考时长（分钟），仅展示", example = "90")
    private Integer durationMinutes;

    /**
     * 完结前必须齐备的打卡节点，逗号分隔，如 {@code DEPART,ARRIVE,FINISH}。
     *
     * <p><b>这是「必须集」而不是「白名单」</b>：不在这串里的节点仍然可以打卡，
     * 只是不打卡也能完结订单。选逗号串而不是 JSON 列，是因为校验代码本来就要
     * 逐项比对枚举 —— 解析失败天然抛业务异常，与
     * {@code OrderServiceImpl#parseStatuses} 的写法同构。</p>
     */
    @Schema(description = "完结前必须齐备的打卡节点，逗号分隔", example = "DEPART,ARRIVE,FINISH")
    private String requiredNodes;

    /** 下单是否必填科室：0-否（代办类）1-是 */
    @TableField("requires_department")
    @Schema(description = "下单是否必填科室：0-否 1-是")
    private Integer requiresDepartment;

    /** 下单是否必填医院：0-否（仅代送资料）1-是 */
    @TableField("requires_hospital")
    @Schema(description = "下单是否必填医院：0-否 1-是")
    private Integer requiresHospital;

    /** 打卡允许偏离服务地址的最大距离（米）；代办类放宽到 5000 */
    @Schema(description = "打卡允许偏离服务地址的最大距离（米）", example = "5000")
    private Integer checkinMaxDistanceMeters;

    /** 状态：0-停用 1-启用（停用即下架，不删行） */
    @Schema(description = "状态：0-停用 1-启用")
    private Integer status;

    /** 展示排序号，越小越靠前 */
    @Schema(description = "展示排序号，越小越靠前")
    private Integer sortNo;

    /** 创建时间（不继承 BaseEntity，故显式声明填充策略） */
    @TableField(value = "create_time", fill = com.baomidou.mybatisplus.annotation.FieldFill.INSERT)
    @Schema(description = "创建时间")
    private LocalDateTime createTime;

    /** 更新时间（不继承 BaseEntity，故显式声明填充策略） */
    @TableField(value = "update_time",
            fill = com.baomidou.mybatisplus.annotation.FieldFill.INSERT_UPDATE)
    @Schema(description = "更新时间")
    private LocalDateTime updateTime;
}
