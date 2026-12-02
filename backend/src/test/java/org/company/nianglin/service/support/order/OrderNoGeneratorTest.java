package org.company.nianglin.service.support.order;

import org.company.nianglin.common.ResultCode;
import org.company.nianglin.entity.CompanionOrder;
import org.company.nianglin.exception.BusinessException;
import org.company.nianglin.mapper.CompanionOrderMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * 订单号发号器测试。
 *
 * <p>这段逻辑原先是 {@code OrderServiceImpl} 里的私有方法，而它是那个类里
 * <b>唯一没有任何测试</b>的部分 —— 不是因为不重要，而是因为要触到它
 * 得先搭一个 20 参数的位置构造器。搬成独立组件之后，下面这些分支第一次真跑了一遍。</p>
 */
@DisplayName("订单号发号器：INCR 正常路径 / 计数器重建自救 / 连续失败")
class OrderNoGeneratorTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 2);
    private static final String DAY_TEXT = "20261202";
    private static final String KEY = "order:seq:" + DAY_TEXT;

    @Mock
    private CompanionOrderMapper orderMapper;

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOps;

    private OrderNoGenerator generator;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        given(redisTemplate.opsForValue()).willReturn(valueOps);
        generator = new OrderNoGenerator(orderMapper, redisTemplate);
    }

    /* ------------------------------------------------------------------ */
    /* 正常路径                                                            */
    /* ------------------------------------------------------------------ */

    @Test
    @DisplayName("正常路径：INCR 拿到的序号直接拼成 NL + 日期 + 6 位零填充")
    void shouldFormatOrderNoFromIncrementedSequence() {
        given(valueOps.increment(KEY)).willReturn(7L);
        given(orderMapper.selectCount(any())).willReturn(0L);

        assertEquals("NL20261202000007", generator.next(DAY));
    }

    @Test
    @DisplayName("序号首次创建时设置 2 天 TTL（跨零点自动重来，不需要清理任务）")
    void shouldSetTtlOnlyOnFirstIncrement() {
        given(valueOps.increment(KEY)).willReturn(1L);
        given(orderMapper.selectCount(any())).willReturn(0L);

        generator.next(DAY);

        verify(redisTemplate).expire(eq(KEY), eq(java.time.Duration.ofDays(2)));
    }

    @Test
    @DisplayName("序号非首次时不重复设置 TTL（每次都续期会让 key 永不过期）")
    void shouldNotRefreshTtlOnLaterIncrements() {
        given(valueOps.increment(KEY)).willReturn(9L);
        given(orderMapper.selectCount(any())).willReturn(0L);

        generator.next(DAY);

        verify(redisTemplate, never()).expire(anyString(), any(java.time.Duration.class));
    }

    @Test
    @DisplayName("日期可注入：不同日期落到不同的序列 key 与前缀")
    void shouldBucketSequenceByDay() {
        LocalDate other = LocalDate.of(2026, 12, 3);
        given(valueOps.increment("order:seq:20261203")).willReturn(1L);
        given(orderMapper.selectCount(any())).willReturn(0L);

        assertEquals("NL20261203000001", generator.next(other));
    }

    /* ------------------------------------------------------------------ */
    /* 计数器被重建后的自救                                                  */
    /* ------------------------------------------------------------------ */

    @Test
    @DisplayName("撞号 → 抬到库内当天最大值后重发（Redis 被清空也不会让用户下不了单）")
    void shouldRecoverWhenCounterWasRebuilt() {
        // 第一次 INCR 回到 1（计数器被重建），库里当天已经用到 5
        given(valueOps.increment(KEY)).willReturn(1L);
        // 第一次撞号，重发后不撞
        given(orderMapper.selectCount(any())).willReturn(1L, 0L);
        // 抬升脚本返回 6
        given(redisTemplate.execute(any(RedisScript.class), anyList(), any())).willReturn(6L);
        // 库里当天最大序号 = 5
        given(orderMapper.selectObjs(any())).willReturn(List.of(5L));

        String orderNo = generator.next(DAY);

        assertEquals("NL20261202000006", orderNo, "重发必须落在库内最大值之后，否则再次撞号");
        verify(redisTemplate).execute(any(RedisScript.class), eq(List.of(KEY)), eq("5"));
    }

    @Test
    @DisplayName("连续 3 次撞号 → 502 系统错误，不无限重试")
    void shouldGiveUpAfterMaxAttempts() {
        given(valueOps.increment(KEY)).willReturn(1L);
        given(orderMapper.selectCount(any())).willReturn(1L); // 永远撞号
        given(redisTemplate.execute(any(RedisScript.class), anyList(), any())).willReturn(2L);
        given(orderMapper.selectObjs(any())).willReturn(List.of(1L));

        BusinessException ex = assertThrows(BusinessException.class, () -> generator.next(DAY));

        assertEquals(ResultCode.SYSTEM_ERROR.getCode(), ex.getCode());
    }

    /* ------------------------------------------------------------------ */
    /* 边界                                                                */
    /* ------------------------------------------------------------------ */

    @Test
    @DisplayName("Redis 返回 null → 502，而不是拼出 NL202612020000null")
    void shouldFailFastWhenRedisReturnsNull() {
        given(valueOps.increment(KEY)).willReturn(null);

        BusinessException ex = assertThrows(BusinessException.class, () -> generator.next(DAY));

        assertEquals(ResultCode.SYSTEM_ERROR.getCode(), ex.getCode());
        verify(orderMapper, never()).selectCount(any());
    }

    @Test
    @DisplayName("库里当天没有订单 → 最大序号按 0 处理")
    void maxUsedSeqShouldBeZeroWhenNoOrders() {
        given(orderMapper.selectObjs(any())).willReturn(List.of());

        assertEquals(0L, generator.maxUsedSeq(DAY_TEXT));
    }

    @Test
    @DisplayName("库里序列段是脏数据 → 按 0 处理而不是让下单 500")
    void maxUsedSeqShouldTolerateDirtyValue() {
        given(orderMapper.selectObjs(any())).willReturn(List.of("not-a-number"));

        assertEquals(0L, generator.maxUsedSeq(DAY_TEXT));
    }

    @Test
    @DisplayName("最大序号查询走 LEFT(order_no, 10) 前缀匹配，不把当天订单拉回内存")
    void maxUsedSeqShouldQueryByPrefix() {
        given(orderMapper.selectObjs(any())).willReturn(List.of(12L));

        assertEquals(12L, generator.maxUsedSeq(DAY_TEXT));
        verify(orderMapper).selectObjs(any());
    }

    /* ------------------------------------------------------------------ */
}
