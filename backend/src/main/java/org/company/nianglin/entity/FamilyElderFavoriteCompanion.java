package org.company.nianglin.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * FamilyElderFavoriteCompanion —— 对应表 {@code family_elder_favorite_companion}（V3.9）。
 *
 * <p>家属为<b>某位老人</b>收藏 / 指定的常用陪诊员。是匹配引擎第六维
 * {@code affinity}（熟识度）的数据源之一；另一半数据（「服务过本老人几单」）
 * 不在本表，而是每次从 {@code companion_order} 现算。</p>
 *
 * <h3>⚠️ 本类刻意不继承 {@link org.company.nianglin.common.BaseEntity}</h3>
 *
 * <p>两处差别都是刻意的，改动前先读 [ADR-0026](../../../../../../docs/adr/0026-favorite-companion-affinity.md)
 * 与 {@code docs/agents/database.md §5.1} 的三问：</p>
 *
 * <ol>
 *   <li><b>没有 {@code deleted} 列。</b>取消收藏 = 物理删除，理由三条：
 *       <ul>
 *         <li>取消收藏后<b>必须能立刻重新收藏</b>（业务需求，不是误操作）；</li>
 *         <li>带 {@code deleted} 且唯一键只含三列 → 删后同键插不进去；</li>
 *         <li>把 {@code deleted} 塞进唯一键 → 约束失去约束力（{@code deleted=1}
 *             的行可无限重复），而读取路径全靠过滤，重复行会污染查询。</li>
 *       </ul>
 *       收藏是<b>用户偏好</b>，不是审计数据 —— 审计诉求在订单与资金上，
 *       不在「谁收藏了谁」。同先例：{@code service_sku}（ADR-0025）。</li>
 *   <li><b>审计列自己声明。</b>不继承 {@code BaseEntity} 就拿不到
 *       {@code create_time} / {@code update_time} 的自动填充，所以这两个字段带
 *       {@code @TableField} 的 fill 声明，语义与 {@code BaseEntity} 完全一致。</li>
 * </ol>
 *
 * <p>⚠️ 本类为持久化实体，禁止直接作为接口返回值；对外统一转
 * {@code FavoriteCompanionVO}（姓名必须脱敏，且不返回手机号 / 身份证号 / 证件 URL）。</p>
 *
 * @author 银龄伴诊团队
 * @since V3.9
 */
@Data
@TableName("family_elder_favorite_companion")
public class FamilyElderFavoriteCompanion {

    /** 主键（自增，业务不使用 UUID 主键） */
    @Schema(description = "主键 ID")
    private Long id;

    /** 操作家属的用户 ID（谁收藏的） */
    @Schema(description = "操作家属的用户 ID")
    private Long familyId;

    /**
     * 老人档案 ID（关系的一极）。
     *
     * <p>唯一键是 {@code (family_id, elder_id, companion_id)}，<b>不是</b>
     * {@code (family_id, companion_id)} —— 否则「给妈妈指定的师傅」
     * 会同时出现在爸爸的候选推荐里。</p>
     */
    @Schema(description = "老人档案 ID")
    private Long elderId;

    /** 陪诊员用户 ID（不是 {@code companion_profile} 主键） */
    @Schema(description = "陪诊员用户 ID")
    private Long companionId;

    /** 关系等级：{@code PRIMARY} 指定为专属 / {@code FAVORITE} 收藏为常用（见 {@code FavoriteLevel}） */
    @Schema(description = "关系等级：PRIMARY-指定为专属 / FAVORITE-收藏为常用")
    private String level;

    /** 收藏时间（名单按它升序：先收藏的在前） */
    @TableField(value = "create_time", fill = FieldFill.INSERT)
    @Schema(description = "收藏时间")
    private LocalDateTime createTime;

    /** 更新时间（改等级时刷新；不继承 BaseEntity，故显式声明填充策略） */
    @TableField(value = "update_time", fill = FieldFill.INSERT_UPDATE)
    @Schema(description = "更新时间")
    private LocalDateTime updateTime;
}
