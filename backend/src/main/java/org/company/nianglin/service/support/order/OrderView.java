package org.company.nianglin.service.support.order;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.company.nianglin.entity.CompanionOrder;
import org.company.nianglin.entity.CompanionProfile;
import org.company.nianglin.entity.ElderProfile;
import org.company.nianglin.mapper.CompanionProfileMapper;
import org.company.nianglin.mapper.OrderReadMapper;
import org.company.nianglin.service.support.UserNameResolver;
import org.company.nianglin.util.MaskUtil;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.Period;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * 把一页订单「读成能展示的东西」—— 姓名、年龄、金额口径的唯一出处。
 *
 * <h3>加深前的样子</h3>
 *
 * <p>「这批订单的老人叫什么、多大、陪诊员是谁」原先在五个地方各写一遍：
 * 家属列表、后台订单列表、履约风险列表、结算列表、导出。每一份都自己
 * 去 {@code OrderReadMapper} 拉老人、自己拼陪诊员姓名的 Map、自己算年龄，
 * 然后各自决定「这一步该不该脱敏」。结果是同一张订单在五个端点上
 * 可能出现五种姓名形态 —— 而且没有人能说清哪一种才是对的，因为
 * 每个调用点都只看得见自己那一段。</p>
 *
 * <h3>为什么年龄与脱敏必须放在一起</h3>
 *
 * <p>这两件事看着无关，其实同一个决定的两半：<b>姓名要不要脱敏取决于「谁在看」，
 * 而年龄之所以能算出来，是因为我们手上有一份老人档案</b>。原先脱敏发生在
 * {@code OrderVO} 工厂里（接收已经算好的年龄），档案查询发生在五个 Service 里 ——
 * 接缝正好切在两者中间，于是「谁该看到全名」这个合规判断被摊到了业务代码里。
 *
 * <p>现在接缝上移：调用点只说「这是给谁看的」（{@link NameStyle}），
 * 姓名形态与年龄一起从同一个模块出来。</p>
 *
 * <h3>一个 adapter</h3>
 *
 * <p>数据来源只有 MySQL（{@code OrderReadMapper} + {@code UserNameResolver}），
 * 没有第二种实现，因此本类<b>不抽接口</b>。接缝在类边界上，不在接口后面。</p>
 *
 * @author 银龄伴诊团队
 * @since ADR-0025 收口
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OrderView {

    private final OrderReadMapper orderReadMapper;
    private final CompanionProfileMapper companionProfileMapper;
    private final UserNameResolver userNameResolver;

    /**
     * 批量读一页订单的展示字段。
     *
     * <p>老人档案在这里一次查完；姓名只在真正被间时才开始查（见 {@link Batch}）——
     * 风险列表只用老人姓名，没必要为它多跑一趟 {@code sys_user}。</p>
     */
    public Batch load(Collection<CompanionOrder> orders) {
        if (orders == null || orders.isEmpty()) {
            return Batch.EMPTY;
        }
        Set<Long> elderIds = new LinkedHashSet<>();
        for (CompanionOrder order : orders) {
            if (order != null && order.getElderId() != null) {
                elderIds.add(order.getElderId());
            }
        }
        return new Batch(loadElders(elderIds), orders, companionProfileMapper, userNameResolver);
    }

    /**
     * 批量取老人档案（{@code id → 档案}）。
     *
     * <p>走 {@code OrderReadMapper} 而不是 {@code ElderProfileMapper}：后者带逻辑删除过滤，
     * 会让已删除档案的历史订单丢失老人姓名，而 M3 的删除流程刻意保留了物理行
     * 正是为了这些历史订单。</p>
     */
    private Map<Long, ElderProfile> loadElders(Set<Long> elderIds) {
        if (elderIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, ElderProfile> map = new HashMap<>();
        for (ElderProfile elder : orderReadMapper.selectEldersIgnoringLogicDelete(elderIds)) {
            map.put(elder.getId(), elder);
        }
        return map;
    }

    /* ================================================================== */
    /* 姓名形态                                                            */
    /* ================================================================== */

    /**
     * 「这个视图的读者能不能看到全名」。
     *
     * <p>这不是样式开关而是<b>合规判断</b>：允许返回全名的位置必须先在
     * {@code docs/agents/business-rules.md} §4.6 的豁免台账里登记过一行。
     * 做成枚举是为了让「这里为什么显示全名」在调用点就看得见，
     * 而不是要读者去翻 {@code OrderVO} 的工厂方法实现。</p>
     */
    public enum NameStyle {
        /** 脱敏：列表 / 大厅 / 后台 / 结算 / 导出 */
        MASKED,
        /** 全名：仅订单详情（访问者已通过 {@code requireInvolved}） */
        FULL
    }

    /* ================================================================== */
    /* 出参                                                                */
    /* ================================================================== */

    /**
     * 一页订单的展示字段快照。
     *
     * <p>行级取值全部走这里，调用点不再自己碰 {@code Map<Long, ElderProfile>} ——
     * 那个 Map 一旦泄漏到业务代码里，「忘了脱敏」就重新变成可能。</p>
     *
     * <p>姓名是<b>惰性</b>的：老人档案在 {@link #load} 时就查完了（列表几乎一定要用），
     * 而 {@code sys_user} 与 {@code companion_profile} 只在第一次真的取名字时才查。
     * 履约风险列表只用老人姓名，没必要为它多跑一趟。</p>
     *
     * @param elders 老人档案（{@code elderId → 档案}）
     */
    public static final class Batch {

        static final Batch EMPTY = new Batch(Map.of(), java.util.List.of(), null, null);

        private final Map<Long, ElderProfile> elders;
        private final Collection<CompanionOrder> orders;
        private final CompanionProfileMapper companionProfileMapper;
        private final UserNameResolver userNameResolver;
        /** 惰性解析结果；{@code null} = 还没查过 */
        private Map<Long, String> userNames;

        /**
         * 供调用方与测试直接构造一页快照。
         *
         * <p>公开是有意的：测试需要在不摸库的前提下造一个「已加载好」的 batch，
         * 而用 {@code @Mock} 模拟本类会把要验的脱敏 / 年龄逻辑一起 mock 掉。</p>
         */
        public Batch(Map<Long, ElderProfile> elders, Collection<CompanionOrder> orders,
                     CompanionProfileMapper companionProfileMapper, UserNameResolver userNameResolver) {
            this.elders = elders == null ? Map.of() : elders;
            this.orders = orders == null ? java.util.List.of() : orders;
            this.companionProfileMapper = companionProfileMapper;
            this.userNameResolver = userNameResolver;
        }

        /** 老人姓名；档案已不存在时返回 {@code null}（不伪造空串） */
        public String elderName(CompanionOrder order, NameStyle style) {
            ElderProfile elder = elderOf(order);
            return apply(elder == null ? null : elder.getName(), style);
        }

        /** 老人年龄；出生日期缺失或档案已删除时返回 {@code null}，不返回 0 */
        public Integer elderAge(CompanionOrder order) {
            return ageOf(elderOf(order));
        }

        /**
         * 陪诊员姓名；未接单时返回 {@code null}。
         *
         * <p>优先级与 {@code UserNameResolver} 一致但多一步：陪诊员的
         * {@code companion_profile.real_name} 是经过资质审核的<b>权威值</b>，
         * {@code sys_user.nickname} 是他自己能改的，所以先看档案、再问 resolver。</p>
         */
        public String companionName(CompanionOrder order, NameStyle style) {
            if (order == null || order.getCompanionId() == null) {
                return null;
            }
            String fromProfile = companionRealName(order.getCompanionId());
            return apply(fromProfile != null ? fromProfile : userNames().get(order.getCompanionId()), style);
        }

        /** 下单家属姓名；结算与导出要展示「谁付钱」 */
        public String familyName(CompanionOrder order, NameStyle style) {
            if (order == null || order.getFamilyId() == null) {
                return null;
            }
            return apply(userNames().get(order.getFamilyId()), style);
        }

        public ElderProfile elderOf(CompanionOrder order) {
            if (order == null || order.getElderId() == null) {
                return null;
            }
            return elders.get(order.getElderId());
        }

        /** 第一次取名字时把整页的用户 id 一次查完，后续都是内存命中 */
        private Map<Long, String> userNames() {
            if (userNames == null) {
                Set<Long> userIds = new LinkedHashSet<>();
                for (CompanionOrder order : orders) {
                    if (order == null) {
                        continue;
                    }
                    if (order.getFamilyId() != null) {
                        userIds.add(order.getFamilyId());
                    }
                    if (order.getCompanionId() != null) {
                        userIds.add(order.getCompanionId());
                    }
                }
                userNames = userNameResolver.resolveAll(userIds);
            }
            return userNames;
        }

        private String companionRealName(Long companionId) {
            if (companionProfileMapper == null) {
                return null;
            }
            for (CompanionProfile profile : companionProfileMapper.selectList(
                    com.baomidou.mybatisplus.core.toolkit.Wrappers.<CompanionProfile>lambdaQuery()
                            .eq(CompanionProfile::getUserId, companionId)
                            .orderByAsc(CompanionProfile::getId)
                            .last("LIMIT 1"))) {
                return profile.getRealName();
            }
            return null;
        }

        private static String apply(String name, NameStyle style) {
            return style == NameStyle.FULL ? name : MaskUtil.name(name);
        }
    }

    /* ================================================================== */
    /* 共用小工具（原先在 5 个类里各写一遍）                                */
    /* ================================================================== */

    /** 由出生日期算年龄；缺档案或缺出生日期返回 {@code null} 而不是 0 */
    public static Integer ageOf(ElderProfile elder) {
        if (elder == null || elder.getBirthDate() == null) {
            return null;
        }
        int years = Period.between(elder.getBirthDate(), LocalDate.now()).getYears();
        return years < 0 ? null : years;
    }

    /**
     * 金额一律两位小数字符串。
     *
     * <p>{@code BigDecimal} 直接序列化给前端会变成数字，JS 的 {@code Number}
     * 表示 128.00 时丢掉末尾的零，前端再格式化就有出现浮点误差的机会 ——
     * 对账场景下「差一分钱」是要被追问的。</p>
     */
    public static String money(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    /** 过滤掉 {@code null} 的 id 集合，供批量查询用 */
    public static Set<Long> idsOf(Collection<CompanionOrder> orders, Function<CompanionOrder, Long> getter) {
        Set<Long> ids = new LinkedHashSet<>();
        if (orders == null) {
            return ids;
        }
        for (CompanionOrder order : orders) {
            if (order == null) {
                continue;
            }
            Long id = getter.apply(order);
            if (id != null) {
                ids.add(id);
            }
        }
        return ids;
    }

    /** 订单号脱敏（后台列表不返回整串） */
    public static String maskedOrderNo(CompanionOrder order) {
        return order == null ? null : MaskUtil.generic(order.getOrderNo(), 4, 4);
    }
}
