package org.company.nianglin.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.company.nianglin.common.ResultCode;
import org.company.nianglin.entity.ServiceSku;
import org.company.nianglin.exception.BusinessException;
import org.company.nianglin.mapper.ServiceSkuMapper;
import org.company.nianglin.service.ServiceSkuService;
import org.company.nianglin.vo.OrderQuoteVO;
import org.company.nianglin.vo.ServiceSkuVO;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 服务商品（SKU）实现（ADR-0025）。
 *
 * <h3>计价规则（全系统唯一一处）</h3>
 *
 * <pre>
 *   fee = base_price + (周末 或 夜间 ? off_hours_extra : 0)
 *   夜间 = hour &gt;= 18 或 hour &lt; 8
 *   周末 = 周六 / 周日
 * </pre>
 *
 * <p>这套规则从一期就存在（原先写在 {@code OrderServiceImpl} 的类常量里），
 * 本版只是把「基数与加价额」从常量搬到 {@code service_sku} 行上，
 * 判断逻辑只此一处。改价 = 改数据，不必改代码、也不必等前端发版。</p>
 *
 * <h3>为什么 {@code calcFee} 不查库</h3>
 *
 * <p>它是一个纯函数：给定 SKU 行与时间，输出金额。单测可以直接构造一首一尾两个
 * {@code ServiceSku} 验证四个象限（工作日夜 / 工作日昼 / 周末昼 / 周末夜），
 * 不需要 Mockito 编排 {@code selectOne}。</p>
 *
 * @author 银龄伴诊团队
 * @since ADR-0025
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ServiceSkuServiceImpl implements ServiceSkuService {

    /** 夜间时段起点：18 点（含）之后算夜间 */
    static final int NIGHT_START_HOUR = 18;

    /** 夜间时段终点：8 点（不含）之前算夜间 */
    static final int NIGHT_END_HOUR = 8;

    /** 触发原因：周末 */
    public static final String REASON_WEEKEND = "WEEKEND";

    /** 触发原因：夜间 */
    public static final String REASON_NIGHT = "NIGHT";

    /** 未触发加价 */
    public static final String REASON_NONE = "NONE";

    /** 启用状态值（与 {@code sys_dict.status} 同口径） */
    static final int STATUS_ENABLED = 1;

    private final ServiceSkuMapper serviceSkuMapper;

    /* ================================================================== */
    /* 查询                                                                */
    /* ================================================================== */

    @Override
    public List<ServiceSkuVO> list(boolean onlyEnabled) {
        return serviceSkuMapper.selectList(Wrappers.<ServiceSku>lambdaQuery()
                        .eq(onlyEnabled, ServiceSku::getStatus, STATUS_ENABLED)
                        .orderByAsc(ServiceSku::getSortNo)
                        .orderByAsc(ServiceSku::getId))
                .stream()
                .map(ServiceSkuVO::of)
                .toList();
    }

    @Override
    public ServiceSku requireEnabled(Long serviceSkuId) {
        if (serviceSkuId == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请选择服务类型");
        }
        ServiceSku sku = serviceSkuMapper.selectById(serviceSkuId);
        if (sku == null) {
            throw new BusinessException(ResultCode.SERVICE_SKU_NOT_FOUND);
        }
        if (sku.getStatus() == null || sku.getStatus() != STATUS_ENABLED) {
            // 已停用与不存在给同一个码：停用是运营侧动作，对下单一方的处置都是「换一个」
            throw new BusinessException(ResultCode.SERVICE_SKU_NOT_FOUND,
                    "「" + sku.getName() + "」已下架，请重新选择服务类型");
        }
        return sku;
    }

    /* ================================================================== */
    /* 报价                                                                */
    /* ================================================================== */

    @Override
    public OrderQuoteVO quote(Long serviceSkuId, LocalDateTime visitTime) {
        if (visitTime == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "请选择预约时间");
        }
        ServiceSku sku = requireEnabled(serviceSkuId);
        String reason = offHoursReason(visitTime);
        boolean applied = !REASON_NONE.equals(reason);
        BigDecimal base = nz(sku.getBasePrice());
        BigDecimal extra = nz(sku.getOffHoursExtra());
        BigDecimal finalFee = calcFee(sku, visitTime);

        return new OrderQuoteVO()
                .setServiceSkuId(sku.getId())
                .setSkuCode(sku.getSkuCode())
                .setSkuName(sku.getName())
                .setBasePrice(ServiceSkuVO.money(base))
                .setOffHoursExtra(ServiceSkuVO.money(extra))
                .setOffHoursApplied(applied)
                .setOffHoursReason(reason)
                .setFinalFee(ServiceSkuVO.money(finalFee))
                .setVisitTime(visitTime);
    }

    @Override
    public BigDecimal calcFee(ServiceSku sku, LocalDateTime visitTime) {
        if (sku == null) {
            throw new BusinessException(ResultCode.SERVICE_SKU_NOT_FOUND);
        }
        BigDecimal base = nz(sku.getBasePrice());
        if (visitTime == null || REASON_NONE.equals(offHoursReason(visitTime))) {
            return base.setScale(2, RoundingMode.HALF_UP);
        }
        return base.add(nz(sku.getOffHoursExtra())).setScale(2, RoundingMode.HALF_UP);
    }

    @Override
    public String offHoursReason(LocalDateTime visitTime) {
        if (visitTime == null) {
            return REASON_NONE;
        }
        // 周末优先报：周六夜里 22 点既满足周末也满足夜间，报「周末」对用户更可解释
        DayOfWeek dayOfWeek = visitTime.getDayOfWeek();
        if (dayOfWeek == DayOfWeek.SATURDAY || dayOfWeek == DayOfWeek.SUNDAY) {
            return REASON_WEEKEND;
        }
        int hour = visitTime.getHour();
        if (hour >= NIGHT_START_HOUR || hour < NIGHT_END_HOUR) {
            return REASON_NIGHT;
        }
        return REASON_NONE;
    }

    private static BigDecimal nz(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }
}
