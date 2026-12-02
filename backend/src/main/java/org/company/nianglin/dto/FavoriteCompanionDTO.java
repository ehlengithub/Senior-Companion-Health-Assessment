package org.company.nianglin.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import lombok.Data;
import lombok.experimental.Accessors;

/**
 * 收藏 / 指定常用陪诊员入参（V3.9）。
 *
 * <p>对应 {@code POST /api/user/elder/{elderId}/favorite-companions}
 * （{@code docs/api/02-elder-family.md} §14.2）。</p>
 *
 * <h3>没有 {@code familyId}，也没有 {@code elderId}</h3>
 *
 * <p>家属取自令牌，老人取自路径变量。把「谁收藏的」「给哪位老人收藏」交给前端决定，
 * 等于允许家属以别人的名义改名单 —— 而这份名单会直接影响<b>匹配排序</b>。
 * 归属校验在服务层走 {@code ElderService#requireAccessible}。</p>
 *
 * <h3>{@code level} 允许不传</h3>
 *
 * <p>不传时按 {@link org.company.nianglin.constant.FavoriteLevel#FAVORITE} 处理。
 * 「收藏」是最高频的动作，「指定为专属」是少数场景 ——
 * 让高频路径少填一个字段，比要求前端每次都显式传更有意义。</p>
 *
 * @author 银龄伴诊团队
 * @since V3.9
 */
@Data
@Accessors(chain = true)
@Schema(description = "收藏 / 指定常用陪诊员入参")
public class FavoriteCompanionDTO {

    @Schema(description = "陪诊员用户 ID（不是 companion_profile 主键）", example = "301")
    @NotNull(message = "请选择陪诊员")
    private Long companionId;

    @Schema(description = "关系等级：PRIMARY-指定为专属 / FAVORITE-收藏为常用；"
            + "不传默认 FAVORITE。大小写不敏感，非法值返回 400",
            example = "PRIMARY")
    private String level;
}
