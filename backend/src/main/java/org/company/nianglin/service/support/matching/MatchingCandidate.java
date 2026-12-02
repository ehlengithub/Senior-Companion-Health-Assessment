package org.company.nianglin.service.support.matching;

import org.company.nianglin.constant.FavoriteLevel;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.List;
import java.util.Map;

/**
 * 候选人快照（V3.4 · FR-Rule / V3.9 · 加熟识度两项）。
 *
 * <h3>为什么是快照而不是实体</h3>
 *
 * <p>规则必须是<b>无 Spring 上下文的纯函数</b>：给它一份快照，它算出一个分。
 * 如果规则直接去查数据库，它就没法被毫秒级地反复测试边界值 ——
 * 而「每个阈值的边界」正是这个引擎最需要被锁住的东西。</p>
 *
 * <h3>字段为什么要「该有的都有」</h3>
 *
 * <p>每个维度可能因为<b>数据缺失</b>而降级（没坐标、没时段、没区域码）。
 * 快照里对应字段就是 {@code null}，规则据此记 0 并在
 * {@link DimensionResult#note()} 里写明原因 —— <b>绝不推断</b>。</p>
 *
 * <h3>⚠️ {@code favoriteLevel} 与 {@code servedElderOrderCount} 是「相对于 target 老人」的</h3>
 *
 * <p>这两项（V3.9 新增）本质是 <b>(老人, 陪诊员) 对</b>的属性，既不属于候选人、
 * 也不属于订单任一侧。而 {@link MatchingRule#evaluate} 的签名固定为
 * {@code (candidate, target)}，没有第三个参数。</p>
 *
 * <p>于是有一条必须守住的纪律：</p>
 * <ul>
 *   <li><b>订单 → 候选</b>（{@code recommendCompanions}）：所有候选对着<b>同一个</b>老人，
 *       一份快照可以复用；</li>
 *   <li><b>候选 → 订单</b>（{@code scoreOrders}，大厅排序）：<b>一个</b>候选对着
 *       <b>N 个</b>订单，每个订单的 {@code elder_id} 都不同 ——
 *       <b>必须按订单重建快照</b>，否则熟识度会张冠李戴：
 *       给 A 老人算出的「服务过 5 单」会被算到 B 老人的订单上。</li>
 * </ul>
 *
 * <p>不改成「给 {@link MatchingRule} 加第三个上下文参数」的理由：那要动五个已有的
 * 纯函数规则与其全部单测，收益只是让签名更「正确」，而按订单重建快照的代价可以忽略
 * （时段与科室单数的 Map 是复用的，重建的只是一个 record）。</p>
 *
 * @param companionId            陪诊员用户 ID
 * @param regionCode             服务区域码（{@code <CITY>_<DISTRICT>}）；无则 {@code null}
 * @param serviceArea            服务区域自由文本（结构化列缺失时的回退匹配依据）
 * @param longitude              陪诊员档案经度；无坐标时 {@code null}
 * @param latitude               陪诊员档案纬度；无坐标时 {@code null}
 * @param slots                  可服务时段；未登记时为空列表
 * @param departmentCounts       该陪诊员在各科室的已完成单数（{@code department -> 单数}）
 * @param rating                 平均评分（0.00–5.00）
 * @param favoriteLevel          家属为<b>本单老人</b>给该陪诊员设的收藏等级；未收藏为 {@code null}
 * @param servedElderOrderCount  该陪诊员<b>服务过本单老人</b>的完成单数（已排除仲裁判责单）；无数据为 0
 * @author 银龄伴诊团队
 * @since V3.4
 */
public record MatchingCandidate(
        Long companionId,
        String regionCode,
        String serviceArea,
        BigDecimal longitude,
        BigDecimal latitude,
        List<AvailableSlot> slots,
        Map<String, Integer> departmentCounts,
        BigDecimal rating,
        FavoriteLevel favoriteLevel,
        int servedElderOrderCount) {

    /** 可服务时段：周内第几天（1=周一 … 7=周日）+ 起止时刻 */
    public record AvailableSlot(int weekday, LocalTime start, LocalTime end) {
    }

    /** 陪诊员有没有坐标 */
    public boolean hasCoordinates() {
        return longitude != null && latitude != null;
    }

    /** 陪诊员有没有登记区域码 */
    public boolean hasRegionCode() {
        return regionCode != null && !regionCode.isBlank();
    }

    /**
     * 换一个「老人视角」重建快照（大厅方向按订单重建用）。
     *
     * <p>只换熟识度两项，其余字段（时段、科室单数、坐标…）原样复用 ——
     * 它们与老人无关，重复查库只是浪费。</p>
     *
     * @param newFavoriteLevel 新老人视角下的收藏等级
     * @param newServedCount   新老人视角下的历史服务单数
     * @return 新的快照
     */
    public MatchingCandidate forElder(FavoriteLevel newFavoriteLevel, int newServedCount) {
        return new MatchingCandidate(companionId, regionCode, serviceArea, longitude, latitude,
                slots, departmentCounts, rating, newFavoriteLevel, newServedCount);
    }
}
