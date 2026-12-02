package org.company.nianglin.service;

import org.company.nianglin.dto.FavoriteCompanionDTO;
import org.company.nianglin.vo.FavoriteCompanionVO;

import java.util.List;

/**
 * 常用陪诊员收藏服务（V3.9）。
 *
 * <p>对应 {@code docs/api/02-elder-family.md} §14，以及
 * [ADR-0026](../../../../docs/adr/0026-favorite-companion-affinity.md)。</p>
 *
 * <h3>这个服务的三个方法都是「集合操作」，不是「记录操作」</h3>
 *
 * <p>{@link #add} 与 {@link #remove} 的语义是「把这个人加入名单」「把这个人移出名单」——
 * 重复加入、移出不存在的人<b>都算成功</b>。这不是偷懒：前端弱网重试必须能安全重发，
 * 而集合操作天然幂等（同族纪律：下单 {@code X-Idempotency-Key}、聊天 {@code clientMsgId}）。</p>
 *
 * <h3>⚠️ 收藏不等于派单</h3>
 *
 * <p>本服务<b>不写 {@code companion_order.companion_id}</b>、不产生任何订单状态变更。
 * 它只改一张偏好表，匹配引擎读它来算第六维 {@code affinity}。
 * 「改变订单归属」的唯一路径仍是管理员改派（ADR-0016 决策 4）。</p>
 *
 * <h3>归属校验</h3>
 *
 * <p>三个方法第一件事都是 {@code ElderService#requireAccessible(elderId)} ——
 * 老人不存在 {@code 2001}，不是当前家属绑定的 {@code 2006}。
 * 角色注解只回答「你是不是家属」，回答不了「这个老人是不是你家的」。</p>
 *
 * @author 银龄伴诊团队
 * @since V3.9
 */
public interface FavoriteCompanionService {

    /**
     * 某位老人的常用陪诊员名单。
     *
     * <p>排序：{@code PRIMARY} 在前，再按收藏时间升序（先收藏的在前）。</p>
     *
     * @param elderId 老人档案 ID
     * @return 名单；没有则返回空列表（不返回 {@code null}）
     */
    List<FavoriteCompanionVO> list(Long elderId);

    /**
     * 收藏 / 指定常用陪诊员，返回<b>更新后的完整名单</b>。
     *
     * <p>语义（详见 {@code docs/api/02-elder-family.md} §14.2）：</p>
     * <ol>
     *   <li><b>幂等</b>：已收藏再调用视为成功，可以重复提交；</li>
     *   <li><b>{@code level=PRIMARY} 自动让上一位专属降级为收藏</b>，不要求用户先取消；</li>
     *   <li><b>可以改等级</b>：同一个人再次调用即可在「收藏」与「专属」之间切换，不受上限影响；</li>
     *   <li><b>上限</b> {@code nianglin.matching.favorite-max-per-elder}（默认 5），
     *       仅当目标不在名单里时可能抛 {@code 2014}。</li>
     * </ol>
     *
     * @param elderId 老人档案 ID
     * @param dto     入参（{@code companionId} 必填，{@code level} 可空默认收藏）
     * @return 更新后的完整名单
     * @throws org.company.nianglin.exception.BusinessException
     *         2001 老人不存在 · 2006 无权访问 · 2007 陪诊员不存在或资质未过 · 2014 已达上限
     */
    List<FavoriteCompanionVO> add(Long elderId, FavoriteCompanionDTO dto);

    /**
     * 取消收藏，返回<b>更新后的完整名单</b>。
     *
     * <p><b>幂等</b>：该行不存在时也返回成功 —— 「移出名单」对不在名单里的人
     * 本来就是成功。物理删除（表上没有 {@code deleted} 列），
     * 所以取消后可以立刻重新收藏。</p>
     *
     * <p>取消的是 {@code PRIMARY} 时<b>不会</b>自动把某位 {@code FAVORITE} 提升为专属 ——
     * 系统不替用户决定「谁顶上」，此后该老人处于「无专属」状态。</p>
     *
     * @param elderId     老人档案 ID
     * @param companionId 陪诊员用户 ID
     * @return 更新后的完整名单
     */
    List<FavoriteCompanionVO> remove(Long elderId, Long companionId);
}
