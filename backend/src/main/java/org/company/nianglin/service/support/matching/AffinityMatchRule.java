package org.company.nianglin.service.support.matching;

import org.company.nianglin.constant.FavoriteLevel;

/**
 * 熟识度匹配规则（V3.9 · FR-Rule）。
 *
 * <h3>口径</h3>
 *
 * <pre>
 * 指定为专属（PRIMARY）                 → 1.0
 * 收藏为常用（FAVORITE）                → 0.7
 * 未收藏，但服务过该老人 N 单            → min(1, N / maxOrders) × 0.5   （封顶 0.5）
 * 都没有                                → 0.0
 * </pre>
 *
 * <h3>为什么分档而不做加法</h3>
 *
 * <p>「收藏」与「服务过」是<b>两种不同强度</b>的信任，不是可以叠加的两个加分项。
 * 家属收藏一个人，往往正是因为他服务过 —— 若把两者相加，同一位陪诊员会被
 * 重复计分两次，而这两次背后只有<b>一件事</b>证据。
 * 所以高强度的档位直接覆盖低强度：有收藏就不再叠加历史单数。</p>
 *
 * <h3>为什么「服务过」封顶 0.5 而不是 1.0</h3>
 *
 * <p>「服务过 N 单」是<b>系统观察到的事实</b>，「家属明确收藏」是<b>人做出的决定</b>。
 * 后者更强：服务过 5 单可能只是每次都随便接了，而收藏意味着家属主动挑了他。
 * 让事实的最高分只到决定的一半，才能保证「我收藏的人排在他前面」这条直觉成立。</p>
 *
 * <h3>为什么这里没有 degraded（降级）</h3>
 *
 * <p>其它维度会因<b>数据缺失</b>而降级（没坐标、没时段）。这一维不会：
 * 「没收藏」与「没服务过」都是<b>确定的事实</b>，不是「算不出来」。
 * 所以 0 分一律进 {@link MatchingScore#mismatches()}，<b>绝不</b>写
 * {@link DimensionResult#note()} —— 把「确实没关系」说成「数据缺失」，
 * 会让运营误以为补资料就能改善排序。</p>
 *
 * @author 银龄伴诊团队
 * @since V3.9
 */
public class AffinityMatchRule implements MatchingRule {

    /** 收藏为常用的得分（低于「指定为专属」） */
    private static final double FAVORITE_SCORE = 0.7D;

    /** 「服务过本老人」部分的得分上限：事实最高只到决定的一半 */
    private static final double SERVED_CEILING = 0.5D;

    /** 熟识度归一化的满量程（单）：服务过该老人达到该单数时历史服务部分拿满 */
    private final int maxOrders;

    public AffinityMatchRule(int maxOrders) {
        this.maxOrders = maxOrders;
    }

    @Override
    public String dimension() {
        return MatchingWeights.DIMENSION_AFFINITY;
    }

    @Override
    public String displayName() {
        return "熟识度";
    }

    @Override
    public DimensionResult evaluate(MatchingCandidate candidate, MatchTarget target) {
        FavoriteLevel level = candidate.favoriteLevel();

        // ① 人做出的决定优先：专属 > 收藏
        if (level == FavoriteLevel.PRIMARY) {
            return DimensionResult.of(1.0D, "您为该老人指定的专属陪诊员");
        }
        if (level == FavoriteLevel.FAVORITE) {
            return DimensionResult.of(FAVORITE_SCORE, "您收藏的常用陪诊员");
        }

        // ② 系统观察到的事实：服务过该老人 N 单（已排除仲裁判责单）
        int served = candidate.servedElderOrderCount();
        if (served > 0) {
            double ratio = Math.min(1.0D, (double) served / maxOrders);
            return DimensionResult.of(ratio * SERVED_CEILING, "服务过该老人 " + served + " 单");
        }

        // ③ 都没有：确定的事实，进 mismatches（不是 degraded）
        return DimensionResult.of(0.0D, "未服务过该老人，也未收藏");
    }
}
