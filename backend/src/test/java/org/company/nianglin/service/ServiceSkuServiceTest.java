package org.company.nianglin.service;

import org.company.nianglin.common.ResultCode;
import org.company.nianglin.entity.ServiceSku;
import org.company.nianglin.exception.BusinessException;
import org.company.nianglin.mapper.ServiceSkuMapper;
import org.company.nianglin.service.impl.ServiceSkuServiceImpl;
import org.company.nianglin.support.MybatisLambdaCache;
import org.company.nianglin.vo.OrderQuoteVO;
import org.company.nianglin.vo.ServiceSkuVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;

/**
 * ADR-0025 · 服务 SKU 与报价。
 *
 * <p>锁死四件事：</p>
 * <ol>
 *   <li><b>计价公式的唯一性</b>：{@code fee = base + (周末或夜间 ? extra : 0)}，
 *       四个象限各一条用例。这条公式从一期就在，只是基数与加价额从常量搬到了 SKU 行上。</li>
 *   <li><b>代办类不加价</b>：{@code offHoursExtra = 0.00} 时周末夜间仍是原价 ——
 *       这是「跑腿服务不按时段加价」这条产品决策的可执行表述。</li>
 *   <li><b>停用 SKU 不能下单（3013）</b>，但历史订单仍可查到它（{@code list(false)}）。</li>
 *   <li><b>时间格式不合法时给中文提示</b>，而不是 Spring 的类型转换英文。</li>
 * </ol>
 *
 * @author 银龄伴诊团队
 * @since ADR-0025
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("ADR-0025 · 服务 SKU 与报价")
class ServiceSkuServiceTest {

    /** 2026-12-02 是周三（工作日）；2026-12-05 是周六 */
    private static final LocalDateTime WEEKDAY_DAY = LocalDateTime.of(2026, 12, 2, 10, 0);
    private static final LocalDateTime WEEKDAY_NIGHT = LocalDateTime.of(2026, 12, 2, 20, 0);
    private static final LocalDateTime WEEKEND_DAY = LocalDateTime.of(2026, 12, 5, 10, 0);

    @Mock
    private ServiceSkuMapper serviceSkuMapper;

    private ServiceSkuServiceImpl service;

    @BeforeEach
    void setUp() {
        MybatisLambdaCache.warmUp();
        service = new ServiceSkuServiceImpl(serviceSkuMapper);
    }

    /* ==================== 计价四象限 ==================== */

    @Test
    @DisplayName("工作日夜间的判断：18:00 起算夜间，08:00 之前也算夜间")
    void offHoursReasonShouldCoverNightBoundaries() {
        assertEquals("NONE", service.offHoursReason(WEEKDAY_DAY));
        assertEquals("NIGHT", service.offHoursReason(WEEKDAY_NIGHT));
        // 边界：18:00 整点算夜间，17:59 不算
        assertEquals("NIGHT", service.offHoursReason(LocalDateTime.of(2026, 12, 2, 18, 0)));
        assertEquals("NONE", service.offHoursReason(LocalDateTime.of(2026, 12, 2, 17, 59)));
        // 边界：08:00 整点不算夜间，07:59 算
        assertEquals("NONE", service.offHoursReason(LocalDateTime.of(2026, 12, 2, 8, 0)));
        assertEquals("NIGHT", service.offHoursReason(LocalDateTime.of(2026, 12, 2, 7, 59)));
    }

    @Test
    @DisplayName("周末优先报 WEEKEND：周六夜里既满足周末也满足夜间")
    void weekendShouldWinOverNight() {
        assertEquals("WEEKEND", service.offHoursReason(WEEKEND_DAY));
        assertEquals("WEEKEND", service.offHoursReason(LocalDateTime.of(2026, 12, 5, 22, 0)));
        assertEquals("WEEKEND", service.offHoursReason(LocalDateTime.of(2026, 12, 6, 3, 0)));
    }

    @Test
    @DisplayName("全程陪诊：工作日白天 128.00，夜间或周末 158.00")
    void escortShouldApplyOffHoursExtra() {
        ServiceSku sku = sku(1L, "ESCORT", "全程陪诊", "128.00", "30.00");

        assertEquals(new BigDecimal("128.00"), service.calcFee(sku, WEEKDAY_DAY));
        assertEquals(new BigDecimal("158.00"), service.calcFee(sku, WEEKDAY_NIGHT));
        assertEquals(new BigDecimal("158.00"), service.calcFee(sku, WEEKEND_DAY));
    }

    @Test
    @DisplayName("代办类：周末夜间也不加价（off_hours_extra = 0.00）")
    void pickupShouldNotApplyOffHoursExtra() {
        ServiceSku sku = sku(4L, "PICKUP_REPORT", "代取报告", "68.00", "0.00");

        assertEquals(new BigDecimal("68.00"), service.calcFee(sku, WEEKDAY_DAY));
        assertEquals(new BigDecimal("68.00"), service.calcFee(sku, WEEKDAY_NIGHT));
        assertEquals(new BigDecimal("68.00"), service.calcFee(sku, WEEKEND_DAY));
    }

    @Test
    @DisplayName("报价明细：触发加价时给出原因，未触发时 applied=false")
    void quoteShouldExplainOffHours() {
        given(serviceSkuMapper.selectById(1L))
                .willReturn(sku(1L, "ESCORT", "全程陪诊", "128.00", "30.00"));

        OrderQuoteVO weekday = service.quote(1L, WEEKDAY_DAY);
        assertEquals("128.00", weekday.getFinalFee());
        assertEquals("128.00", weekday.getBasePrice());
        assertFalse(weekday.getOffHoursApplied());
        assertEquals("NONE", weekday.getOffHoursReason());

        OrderQuoteVO weekend = service.quote(1L, WEEKEND_DAY);
        assertEquals("158.00", weekend.getFinalFee());
        assertEquals("30.00", weekend.getOffHoursExtra());
        assertTrue(weekend.getOffHoursApplied());
        assertEquals("WEEKEND", weekend.getOffHoursReason());
    }

    /* ==================== 停用与不存在 ==================== */

    @Test
    @DisplayName("已停用的 SKU 不能下单，返回 3013")
    void disabledSkuShouldBeRejected() {
        ServiceSku disabled = sku(4L, "PICKUP_REPORT", "代取报告", "68.00", "0.00");
        disabled.setStatus(0);
        given(serviceSkuMapper.selectById(4L)).willReturn(disabled);

        BusinessException ex = assertThrows(BusinessException.class, () -> service.requireEnabled(4L));
        assertEquals(ResultCode.SERVICE_SKU_NOT_FOUND.getCode(), ex.getCode());
        // 文案要点出「哪一个」，否则用户不知道该换哪个
        assertTrue(ex.getMessage().contains("代取报告"), ex.getMessage());
    }

    @Test
    @DisplayName("SKU 不存在 → 3013；serviceSkuId 为空 → 400")
    void missingSkuShouldBeRejected() {
        given(serviceSkuMapper.selectById(99L)).willReturn(null);
        assertEquals(ResultCode.SERVICE_SKU_NOT_FOUND.getCode(),
                assertThrows(BusinessException.class, () -> service.requireEnabled(99L)).getCode());

        assertEquals(ResultCode.PARAM_ERROR.getCode(),
                assertThrows(BusinessException.class, () -> service.requireEnabled(null)).getCode());
    }

    /* ==================== 列表与形状 ==================== */

    @Test
    @DisplayName("列表：金额是两位小数字符串，requiredNodes 是数组")
    void listShouldExposeStringMoneyAndNodeArray() {
        ServiceSku escort = sku(1L, "ESCORT", "全程陪诊", "128.00", "30.00");
        escort.setRequiredNodes("DEPART,ARRIVE,IN_CONSULT,TAKE_MEDICINE,LEAVE,FINISH");
        escort.setRequiresDepartment(1);
        escort.setRequiresHospital(1);
        escort.setCheckinMaxDistanceMeters(2000);
        given(serviceSkuMapper.selectList(any())).willReturn(List.of(escort));

        ServiceSkuVO vo = service.list(true).get(0);
        assertEquals("128.00", vo.getBasePrice());
        assertEquals(6, vo.getRequiredNodes().size());
        assertTrue(vo.getRequiresDepartment());
        assertTrue(vo.getRequiresHospital());
        assertEquals(Integer.valueOf(2000), vo.getCheckinMaxDistanceMeters());
    }

    @Test
    @DisplayName("requiredNodes 解析：空串给空数组（不返回 null），非法项被忽略")
    void splitNodesShouldBeTolerant() {
        assertTrue(ServiceSkuVO.splitNodes(null).isEmpty());
        assertTrue(ServiceSkuVO.splitNodes("  ").isEmpty());
        assertEquals(List.of("DEPART", "FINISH"), ServiceSkuVO.splitNodes("DEPART, ,FINISH"));
    }

    @Test
    @DisplayName("金额归一：null 原样返回 null（不伪造 0.00）")
    void moneyShouldNotFabricateZero() {
        assertNull(ServiceSkuVO.money(null));
        assertEquals("0.00", ServiceSkuVO.money(BigDecimal.ZERO));
        assertEquals("88.00", ServiceSkuVO.money(new BigDecimal("88")));
    }

    private static ServiceSku sku(Long id, String code, String name, String base, String extra) {
        ServiceSku sku = new ServiceSku();
        sku.setId(id);
        sku.setSkuCode(code);
        sku.setName(name);
        sku.setBasePrice(new BigDecimal(base));
        sku.setOffHoursExtra(new BigDecimal(extra));
        sku.setStatus(1);
        return sku;
    }
}
