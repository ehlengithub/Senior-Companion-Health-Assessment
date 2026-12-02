package org.company.nianglin.controller.user;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.company.nianglin.common.PageResult;
import org.company.nianglin.common.Result;
import org.company.nianglin.constant.RoleConstants;
import org.company.nianglin.dto.ElderBindDTO;
import org.company.nianglin.dto.ElderCreateDTO;
import org.company.nianglin.dto.ElderQuery;
import org.company.nianglin.dto.ElderUpdateDTO;
import org.company.nianglin.dto.FavoriteCompanionDTO;
import org.company.nianglin.service.ElderService;
import org.company.nianglin.service.FavoriteCompanionService;
import org.company.nianglin.vo.ElderIdVO;
import org.company.nianglin.vo.ElderVO;
import org.company.nianglin.vo.FavoriteCompanionVO;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 老人档案接口。
 *
 * <p>对应 {@code docs/api/02-elder-family.md} §6 ~ §14。</p>
 *
 * <h3>这里的 {@code @PreAuthorize} 只做了一半的事</h3>
 *
 * <p>注解解决的是「<b>你是不是家属</b>」，解决不了「<b>这个老人是不是你家的</b>」。
 * 家属 A 拿自己的令牌请求 {@code /api/user/elder/402}（家属 B 的老人），
 * {@code hasRole('FAMILY')} 会放行，真正拦住他的是 Service 里的归属校验（返回 2006）。
 * 写新接口时不要只加注解就以为安全了。</p>
 *
 * <h3>为什么 {@code GET /{id}} 允许 ELDER 进来</h3>
 *
 * <p>老人账号虽然只读，但得能看到自己的档案（这是 GET，不被只读拦截器拦）。
 * 所以这里放行 ELDER，由 Service 判断「这条档案的 {@code user_id} 是不是他自己」，
 * 不是就 2006。放行一个角色 + 服务端做归属判断，比在这里堆路径规则可靠。</p>
 *
 * @author 银龄伴诊团队
 * @since M3
 */
@Slf4j
@RestController
@RequestMapping("/api/user/elder")
@RequiredArgsConstructor
@Tag(name = "02-用户与档案", description = "老人档案增删改查与家属绑定")
public class ElderController {

    private final ElderService elderService;
    private final FavoriteCompanionService favoriteCompanionService;

    /* ==================== 档案 CRUD ==================== */

    @Operation(summary = "我的老人档案列表",
            description = "只返回当前登录家属有效绑定的老人；列表页姓名与手机号脱敏，"
                    + "不返回身份证号、地址与病史")
    @PreAuthorize("hasRole('" + RoleConstants.FAMILY + "')")
    @GetMapping
    public Result<PageResult<ElderVO>> page(@Valid ElderQuery query) {
        return Result.success(elderService.page(query));
    }

    @Operation(summary = "新增老人档案",
            description = "家属代为建档（老人可以没有登录账号）。建档后自动建立绑定关系并标记为已绑定。"
                    + "不接受 age 字段，年龄由出生日期实时计算")
    @PreAuthorize("hasRole('" + RoleConstants.FAMILY + "')")
    @PostMapping
    public Result<ElderIdVO> create(@Valid @RequestBody ElderCreateDTO dto) {
        return Result.success("添加成功", ElderIdVO.of(elderService.create(dto)));
    }

    @Operation(summary = "老人档案详情",
            description = "家属须为绑定人，管理员可读任意档案，老人只能读自己的档案。"
                    + "身份证号返回脱敏串，地址门牌号打码")
    @PreAuthorize("hasAnyRole('" + RoleConstants.FAMILY + "','"
            + RoleConstants.ADMIN + "','" + RoleConstants.ELDER + "')")
    @GetMapping("/{id}")
    public Result<ElderVO> detail(
            @Parameter(description = "老人档案 ID", example = "401") @PathVariable("id") Long id) {
        return Result.success(elderService.detail(id));
    }

    @Operation(summary = "修改老人档案",
            description = "局部更新：字段不传表示不修改，传空串表示清空该字段")
    @PreAuthorize("hasRole('" + RoleConstants.FAMILY + "')")
    @PutMapping("/{id}")
    public Result<Void> update(
            @Parameter(description = "老人档案 ID", example = "401") @PathVariable("id") Long id,
            @Valid @RequestBody ElderUpdateDTO dto) {
        elderService.update(id, dto);
        return Result.success("保存成功", null);
    }

    @Operation(summary = "删除老人档案",
            description = "逻辑删除，保留历史订单与用药记录的关联。"
                    + "存在进行中的订单时返回 409")
    @PreAuthorize("hasRole('" + RoleConstants.FAMILY + "')")
    @DeleteMapping("/{id}")
    public Result<Void> delete(
            @Parameter(description = "老人档案 ID", example = "401") @PathVariable("id") Long id) {
        elderService.delete(id);
        return Result.success("已删除", null);
    }

    /* ==================== 绑定 / 解绑 ==================== */

    @Operation(summary = "绑定老人账号",
            description = "凭老人注册手机号认领已有账号。一期只支持 bindType=PHONE；"
                    + "INVITE_CODE 返回 501。一个老人只允许被一位主要家属绑定")
    @PreAuthorize("hasRole('" + RoleConstants.FAMILY + "')")
    @PostMapping("/bind")
    public Result<ElderIdVO> bind(@Valid @RequestBody ElderBindDTO dto) {
        return Result.success("绑定成功", ElderIdVO.of(elderService.bind(dto)));
    }

    @Operation(summary = "解绑老人",
            description = "解除当前家属与老人的绑定关系。存在进行中的订单时返回 409")
    @PreAuthorize("hasRole('" + RoleConstants.FAMILY + "')")
    @DeleteMapping("/{id}/bind")
    public Result<Void> unbind(
            @Parameter(description = "老人档案 ID", example = "401") @PathVariable("id") Long id) {
        elderService.unbind(id);
        return Result.success("已解绑", null);
    }

    /* ==================== 常用陪诊员收藏（V3.9） ==================== */

    @Operation(summary = "常用陪诊员名单（V3.9）",
            description = "返回当前家属为这位老人收藏 / 指定的常用陪诊员。"
                    + "排序：「指定为专属」在前，再按收藏时间升序。"
                    + "每条带 `servedThisElderCount`（服务过该老人的单数，与匹配引擎熟识度维度**同源**）"
                    + "与 `available` / `unavailableReason`（当前能否接单）。"
                    + "<b>不可接单的收藏行保留但标注、绝不自动删除</b> —— 休息中与健康证过期都是临时状态，"
                    + "自动删掉等于家属第二天回来发现名单空了。"
                    + "⚠️ 姓名脱敏，且<b>不返回手机号 / 身份证号 / 证件 URL</b>，与「陪诊员公开资料」同一口径。"
                    + "⚠️ 收藏只影响候选推荐的排序（熟识度维度），<b>不产生任何订单归属变更</b>")
    @PreAuthorize("hasRole('" + RoleConstants.FAMILY + "')")
    @GetMapping("/{elderId}/favorite-companions")
    public Result<List<FavoriteCompanionVO>> favoriteCompanions(
            @Parameter(description = "老人档案 ID", example = "401")
            @PathVariable("elderId") Long elderId) {
        return Result.success(favoriteCompanionService.list(elderId));
    }

    @Operation(summary = "收藏 / 指定常用陪诊员（V3.9）",
            description = "把一位陪诊员加入该老人的常用名单，返回**更新后的完整名单**（前端就地回填）。"
                    + "`level=PRIMARY` 表示指定为专属，`FAVORITE`（缺省）表示收藏为常用。"
                    + "<b>集合语义、幂等</b>：已收藏再调用视为成功（不报 409），前端弱网可直接重发；"
                    + "同一人再次调用即可在「收藏」与「专属」之间切换。"
                    + "<b>设专属会自动把上一位专属降级为收藏</b>，不要求用户先手动取消 —— "
                    + "一位老人至多一位专属，降级比静默删除更尊重用户数据。"
                    + "上限 `nianglin.matching.favorite-max-per-elder`（默认 5），"
                    + "<b>仅当目标不在名单里</b>时才可能返回 2014（已在名单里改等级不受上限影响）。"
                    + "陪诊员不存在或资质未过返回 2007 / 2003。"
                    + "⚠️ 本接口<b>不会</b>把订单指派给他：推荐与派单是两件事（ADR-0016 决策 4）")
    @PreAuthorize("hasRole('" + RoleConstants.FAMILY + "')")
    @PostMapping("/{elderId}/favorite-companions")
    public Result<List<FavoriteCompanionVO>> addFavoriteCompanion(
            @Parameter(description = "老人档案 ID", example = "401")
            @PathVariable("elderId") Long elderId,
            @Valid @RequestBody FavoriteCompanionDTO dto) {
        return Result.success("已保存常用陪诊员", favoriteCompanionService.add(elderId, dto));
    }

    @Operation(summary = "取消收藏常用陪诊员（V3.9）",
            description = "把一位陪诊员移出该老人的常用名单，返回**更新后的完整名单**。"
                    + "<b>幂等</b>：该人不在名单里也返回成功 —— 「移出名单」对不在名单里的人本来就是成功。"
                    + "<b>物理删除</b>（表上无 deleted 列），所以取消后可以立刻重新收藏。"
                    + "取消的是专属时**不会**自动把某位收藏提升为专属 —— 系统不替用户决定「谁顶上」")
    @PreAuthorize("hasRole('" + RoleConstants.FAMILY + "')")
    @DeleteMapping("/{elderId}/favorite-companions/{companionId}")
    public Result<List<FavoriteCompanionVO>> removeFavoriteCompanion(
            @Parameter(description = "老人档案 ID", example = "401")
            @PathVariable("elderId") Long elderId,
            @Parameter(description = "陪诊员用户 ID", example = "301")
            @PathVariable("companionId") Long companionId) {
        return Result.success("已取消收藏", favoriteCompanionService.remove(elderId, companionId));
    }
}
