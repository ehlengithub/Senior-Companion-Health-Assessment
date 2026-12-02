package org.company.nianglin.service.support.order;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import lombok.extern.slf4j.Slf4j;
import org.company.nianglin.common.ResultCode;
import org.company.nianglin.constant.RedisKeyConstants;
import org.company.nianglin.entity.CompanionOrder;
import org.company.nianglin.exception.BusinessException;
import org.company.nianglin.mapper.CompanionOrderMapper;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * 订单号发号器 —— {@code NL + yyyyMMdd + 6 位当日序列}。
 *
 * <h3>为什么从 {@code OrderServiceImpl} 里搬出来</h3>
 *
 * <p>这段逻辑有 40 行、5 个常量和一段 Lua 脚本，原先和下单业务挤在同一个类里，
 * 而它的<b>接缝其实很干净</b>：输入只有「哪一天」和「谁在占用号」，
 * 输出只有一个字符串。偏偏它又是那个类里<b>唯一完全没有测试</b>的部分 ——
 * 因为要触到它，得先手搭 20 个位置参数的构造器，再 mock 三条 Redis 调用链。
 * 搬出来之后它能被单独测：给它一个假的 Mapper 和假的 Redis，就能把
 * 「计数器被清空后如何自救」这条分支真正跑一遍。</p>
 *
 * <h3>正常路径：Redis INCR，而不是「查当天最大 + 1」</h3>
 *
 * <p>后者在并发下两个请求会读到同一个最大值，然后一起撞上 {@code uk_order_no}
 * 唯一索引 —— 下单接口在高峰期随机失败，且失败原因对用户完全不可理解。
 * {@code INCR} 是单线程原子的，天然不重复。</p>
 *
 * <p>序列 key 按天分桶并设 2 天 TTL，因此跨零点自动从 1 重新开始，不需要清理任务。</p>
 *
 * <h3>为什么还要补一次唯一性兜底</h3>
 *
 * <p>{@code INCR} 的「不重复」有一个隐含前提：<b>计数器活得比当天已发出的订单号更久</b>。
 * 这个前提是会被打破的 —— Redis 被清空、未开持久化重启、或 key 的 2 天 TTL 先到期，
 * 而当天已发出的订单号还留在库里。此时计数器从 1 重新开始，直接撞上
 * {@code uk_order_no}，用户看到的是下单接口报「该记录已存在」（409）：
 * 既看不懂，也无法自救 —— 重试多少次都一样，直到计数器自己爬过冲突值。</p>
 *
 * <p>所以每次发号后补一次唯一性判断：命中已存在的号就说明计数器失效了，
 * 把计数器<b>原子地</b>抬到「库里当天已用的最大序号」之后重新发号。
 * 代价是每单多一次走唯一索引的等值查询 —— 换的是「Redis 数据丢了也不会让用户下不了单」，
 * 在下单这种低频写路径上这个交换是划算的。</p>
 *
 * @author 银龄伴诊团队
 * @since ADR-0025 收口
 */
@Slf4j
@Component
public class OrderNoGenerator {

    /** 订单号前缀 */
    private static final String PREFIX = "NL";

    private static final DateTimeFormatter DAY_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd");

    /** 当日序列宽度；改它会改订单号长度，历史数据不跟着变 —— 不要动 */
    private static final int SEQ_WIDTH = 6;

    /** 序列段在订单号里的起始位置（1-based）：前缀 2 位 + 日期 8 位之后 */
    private static final int SEQ_START = PREFIX.length() + 8 + 1;

    /** 序列 key 保留 2 天：跨零点后旧 key 自然过期，不必手动清理 */
    private static final Duration SEQ_TTL = Duration.ofDays(2);

    /** 发号的最大尝试次数：撞号只可能是计数器被重建，正常第二次必成 */
    private static final int MAX_ATTEMPTS = 3;

    /**
     * 「抬升到至少 floor，再自增并返回新值」的原子脚本。
     *
     * <p>用 Lua 而不是「先 GET 再 SET」：并发下「自己读到 18、另一个线程已经涨到 25、
     * 自己再写回 18」会把已经发出去的号又发一遍 —— 兜底逻辑自己制造重复。
     * 判断与自增放进一次 Redis 调用才安全；计数器只增不减。</p>
     */
    private static final DefaultRedisScript<Long> RAISE_SEQ_SCRIPT = new DefaultRedisScript<>(
            "local cur = tonumber(redis.call('GET', KEYS[1]) or '0') "
                    + "local floor = tonumber(ARGV[1]) "
                    + "if cur < floor then redis.call('SET', KEYS[1], floor) end "
                    + "return redis.call('INCR', KEYS[1])",
            Long.class);

    private final CompanionOrderMapper orderMapper;
    private final StringRedisTemplate redisTemplate;

    public OrderNoGenerator(CompanionOrderMapper orderMapper, StringRedisTemplate redisTemplate) {
        this.orderMapper = orderMapper;
        this.redisTemplate = redisTemplate;
    }

    /**
     * 发一个新的订单号。
     *
     * @return 形如 {@code NL20261202000007}
     * @throws BusinessException 连续 {@value #MAX_ATTEMPTS} 次都撞号 / Redis 不可用
     */
    public String next() {
        return next(LocalDate.now());
    }

    /**
     * 发一个指定日期的订单号。
     *
     * <p>日期可注入是为了让「跨零点」与「计数器被重建」这两条分支能被测试真正走到 ——
     * 原先日期写死在方法体里，这两条分支只能靠读代码相信它是对的。</p>
     */
    public String next(LocalDate day) {
        String dayText = day.format(DAY_FORMAT);
        String key = RedisKeyConstants.orderSeq(dayText);

        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            Long seq;
            if (attempt == 1) {
                seq = redisTemplate.opsForValue().increment(key);
                if (seq != null && seq == 1L) {
                    redisTemplate.expire(key, SEQ_TTL);
                }
            } else {
                // 冲突后的重新发号：先抬到库内当天最大值再原子取号
                seq = raiseSeqAbove(key, maxUsedSeq(dayText));
            }

            if (seq == null) {
                log.error("订单号生成失败：Redis 未返回序列值 | key={}", key);
                throw new BusinessException(ResultCode.SYSTEM_ERROR, "订单号生成失败，请稍后重试");
            }

            String orderNo = PREFIX + dayText + String.format("%0" + SEQ_WIDTH + "d", seq);
            if (!exists(orderNo)) {
                return orderNo;
            }

            log.warn("订单号已存在，判定为当日序列计数器失效，将抬升至库内最大序号后重发 | "
                    + "conflict={} | dbMaxSeq={} | attempt={}", orderNo, maxUsedSeq(dayText), attempt);
        }

        log.error("订单号连续 {} 次生成失败，当日序列异常 | day={}", MAX_ATTEMPTS, dayText);
        throw new BusinessException(ResultCode.SYSTEM_ERROR, "订单号生成失败，请稍后重试");
    }

    /** 订单号是否已存在（走 {@code uk_order_no} 唯一索引的等值查询） */
    protected boolean exists(String orderNo) {
        Long count = orderMapper.selectCount(new LambdaQueryWrapper<CompanionOrder>()
                .eq(CompanionOrder::getOrderNo, orderNo));
        return count != null && count > 0L;
    }

    /**
     * 库里当天已用掉的最大序号。
     *
     * <p>订单号长度固定（前缀 + 8 位日期 + 6 位序列），所以直接在 SQL 里
     * 截取序列段取最大值，而不是把当天所有订单号拉回内存自己解析。</p>
     */
    protected long maxUsedSeq(String dayText) {
        QueryWrapper<CompanionOrder> wrapper = new QueryWrapper<>();
        wrapper.select("IFNULL(MAX(CAST(SUBSTRING(`order_no`, " + SEQ_START
                        + ") AS UNSIGNED)), 0)")
                .likeRight("order_no", PREFIX + dayText);
        List<Object> values = orderMapper.selectObjs(wrapper);
        if (values == null || values.isEmpty() || values.get(0) == null) {
            return 0L;
        }
        Object value = values.get(0);
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return Long.parseLong(String.valueOf(value));
        } catch (NumberFormatException e) {
            // 库里出现非数字序列段 = 数据脏了。回 0 让发号继续，
            // 撞号后由重发分支抬升；这里让下单 500 代价更大。
            log.warn("当天最大序号解析失败，按 0 处理 | day={} | value={}", dayText, value);
            return 0L;
        }
    }

    /**
     * 把当日序列计数器抬到 {@code floor} 之上并原子取下一个号。
     *
     * @param floor 已用掉的最大序号，返回值为 {@code max(当前值, floor) + 1}
     */
    protected Long raiseSeqAbove(String key, long floor) {
        return redisTemplate.execute(RAISE_SEQ_SCRIPT, List.of(key), String.valueOf(floor));
    }

    /** 仅供测试断言「今天应该是什么前缀」 */
    static String dayText(LocalDateTime moment) {
        return moment.format(DAY_FORMAT);
    }
}
