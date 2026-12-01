package org.company.nianglin.service.support.sku;

import org.company.nianglin.constant.CheckinNode;
import org.company.nianglin.entity.CompanionOrder;
import org.company.nianglin.entity.ServiceSku;
import org.company.nianglin.mapper.ServiceSkuMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.BDDMockito.given;

/**
 * {@link ServiceSkuTerms} 的口径测试。
 *
 * <p>这个类存在的意义就是让「三处解析各写一遍」变成「一处」，
 * 所以用例的重点不在单点行为，而在<b>两个调用方拿到的答案是否一致</b>：
 * 进度上报要「配置里有什么」，完结校验要「配置坏了时最严是什么」。</p>
 */
@DisplayName("SKU 履约口径")
class ServiceSkuTermsTest {

    private static final Long SKU_ID = 1L;
    private static final Long ORDER_ID = 2001L;

    @Mock
    private ServiceSkuMapper serviceSkuMapper;

    private ServiceSkuTerms terms;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        terms = new ServiceSkuTerms(serviceSkuMapper, 2000);
    }

    /* ------------------------------------------------------------------ */
    /* 解析                                                                */
    /* ------------------------------------------------------------------ */

    @Test
    @DisplayName("正常逗号串 → 按配置顺序返回枚举，空项被忽略")
    void parseShouldKeepOrderAndSkipBlanks() {
        ServiceSkuTerms.ParseResult result = ServiceSkuTerms.parse(" DEPART, ,ARRIVE,,FINISH ", "ESCORT");

        assertEquals(List.of(CheckinNode.DEPART, CheckinNode.ARRIVE, CheckinNode.FINISH), result.nodes());
        assertTrue(result.illegalValues().isEmpty());
    }

    @Test
    @DisplayName("非法值被跳过并记账，其余正确节点仍然生效（不因一个拼错作废整串）")
    void parseShouldSkipIllegalValuesWithoutDiscardingOthers() {
        ServiceSkuTerms.ParseResult result = ServiceSkuTerms.parse("ARRIVE,PICK_UP_REPORT,FINISH", "ESCORT");

        assertEquals(List.of(CheckinNode.ARRIVE, CheckinNode.FINISH), result.nodes());
        assertEquals(List.of("PICK_UP_REPORT"), result.illegalValues());
    }

    @Test
    @DisplayName("null / 空串 / 全空白 → 空结果，不抛异常")
    void parseShouldTolerateEmptyInput() {
        assertTrue(ServiceSkuTerms.parse(null, "ESCORT").nodes().isEmpty());
        assertTrue(ServiceSkuTerms.parse("", "ESCORT").nodes().isEmpty());
        assertTrue(ServiceSkuTerms.parse("   ", "ESCORT").nodes().isEmpty());
        assertTrue(ServiceSkuTerms.nodeNames(null, "ESCORT").isEmpty());
    }

    @Test
    @DisplayName("重复节点去重，不会让「必填两个」变成「必填三个」")
    void parseShouldDeduplicate() {
        assertEquals(List.of(CheckinNode.ARRIVE, CheckinNode.FINISH),
                ServiceSkuTerms.parse("ARRIVE,FINISH,ARRIVE", "ESCORT").nodes());
    }

    @Test
    @DisplayName("展示层与履约层洗过同一份解析：nodeNames 与 parse 结果一致")
    void nodeNamesShouldMatchParse() {
        String raw = "DEPART,ARRIVE,OPS_REPORT,FINISH";
        assertEquals(ServiceSkuTerms.parse(raw, "ESCORT").nodes().stream()
                        .map(CheckinNode::name).toList(),
                ServiceSkuTerms.nodeNames(raw, "ESCORT"));
    }

    /* ------------------------------------------------------------------ */
    /* 口径：两个调用方看到的是同一份配置                                    */
    /* ------------------------------------------------------------------ */

    @Test
    @DisplayName("配了必填节点 → 进度与完结拿到同一组节点")
    void ofAndCompletionShouldAgreeWhenConfigured() {
        CompanionOrder order = orderWithSku();
        given(serviceSkuMapper.selectById(SKU_ID)).willReturn(sku("ESCORT", "DEPART,ARRIVE,FINISH", 2000));

        ServiceSkuTerms.Terms t = terms.of(order);

        assertEquals(List.of("DEPART", "ARRIVE", "FINISH"), t.requiredNodeNames());
        assertEquals(terms.completionRequiredNodes(order), t.requiredNodes());
        assertFalse(t.degraded());
    }

    @Test
    @DisplayName("SKU 未配必填节点 → 进度拿空集（回落序号口径），完结拿「到院+完成」")
    void completionShouldFallBackToStrictWhenNotConfigured() {
        CompanionOrder order = orderWithSku();
        given(serviceSkuMapper.selectById(SKU_ID)).willReturn(sku("PICKUP_REPORT", null, 5000));

        ServiceSkuTerms.Terms t = terms.of(order);

        assertTrue(t.requiredNodeNames().isEmpty(), "进度侧要知道「一个必填都没有」");
        assertEquals(List.of(CheckinNode.ARRIVE, CheckinNode.FINISH),
                terms.completionRequiredNodes(order), "完结侧宁严勿松");
        assertTrue(t.degraded(), "回落必须可见");
    }

    @Test
    @DisplayName("SKU 行不存在 → 不抛异常，回落兜底阈值 + 最严节点")
    void missingSkuShouldDegradeInsteadOfThrowing() {
        CompanionOrder order = orderWithSku();
        given(serviceSkuMapper.selectById(SKU_ID)).willReturn(null);

        ServiceSkuTerms.Terms t = terms.of(order);

        assertEquals(2000, t.checkinMaxDistanceMeters());
        assertEquals("SKU 行不存在", t.degradedReason());
        assertEquals(List.of(CheckinNode.ARRIVE, CheckinNode.FINISH),
                terms.completionRequiredNodes(order));
    }

    @Test
    @DisplayName("读库抛异常 → 吞掉 + 回落（完结主路径不因一行配置脏了就 500）")
    void mapperFailureShouldDegradeInsteadOfPropagating() {
        CompanionOrder order = orderWithSku();
        given(serviceSkuMapper.selectById(SKU_ID)).willThrow(new IllegalStateException("db down"));

        ServiceSkuTerms.Terms t = terms.of(order);

        assertEquals(2000, t.checkinMaxDistanceMeters());
        assertNotNull(t.degradedReason());
        assertEquals(2, terms.completionRequiredNodes(order).size());
    }

    @Test
    @DisplayName("订单没有 service_sku_id（V19 前历史单）→ 回落，而不是让校验静默失效")
    void orderWithoutSkuShouldFallBack() {
        CompanionOrder order = new CompanionOrder();
        order.setId(ORDER_ID);

        ServiceSkuTerms.Terms t = terms.of(order);

        assertEquals(2000, t.checkinMaxDistanceMeters());
        assertEquals("订单未关联 SKU", t.degradedReason());
        assertEquals(List.of(CheckinNode.ARRIVE, CheckinNode.FINISH),
                terms.completionRequiredNodes(order));
    }

    /* ------------------------------------------------------------------ */
    /* 另外两件事实                                                        */
    /* ------------------------------------------------------------------ */

    @Test
    @DisplayName("打卡阈值按 SKU 走：代办类 5000，陪诊类 2000")
    void checkinDistanceShouldComeFromSku() {
        given(serviceSkuMapper.selectById(SKU_ID)).willReturn(sku("PICKUP_REPORT", "DEPART,FINISH", 5000));
        assertEquals(5000, terms.of(orderWithSku()).checkinMaxDistanceMeters());

        given(serviceSkuMapper.selectById(SKU_ID)).willReturn(sku("ESCORT", "DEPART,FINISH", 2000));
        assertEquals(2000, terms.of(orderWithSku()).checkinMaxDistanceMeters());
    }

    @Test
    @DisplayName("SKU 未配阈值（null / 0）→ 回落全局配置，并标记为回落")
    void blankDistanceShouldFallBackToGlobal() {
        given(serviceSkuMapper.selectById(SKU_ID)).willReturn(sku("ESCORT", "DEPART,FINISH", null));

        ServiceSkuTerms.Terms t = terms.of(orderWithSku());
        assertEquals(2000, t.checkinMaxDistanceMeters());

        given(serviceSkuMapper.selectById(SKU_ID)).willReturn(sku("ESCORT", "DEPART,FINISH", 0));
        assertEquals(2000, terms.of(orderWithSku()).checkinMaxDistanceMeters());
    }

    @Test
    @DisplayName("必填开关按 SKU 走：陪诊要科室，代送资料两样都不要")
    void requiredFlagsShouldComeFromSku() {
        ServiceSku escort = sku("ESCORT", "DEPART,FINISH", 2000);
        escort.setRequiresDepartment(1);
        escort.setRequiresHospital(1);
        ServiceSkuTerms.Terms e = terms.of(escort);
        assertTrue(e.requiresDepartment());
        assertTrue(e.requiresHospital());

        ServiceSku deliver = sku("DELIVER_DOC", "DEPART,FINISH", 5000);
        deliver.setRequiresDepartment(0);
        deliver.setRequiresHospital(0);
        ServiceSkuTerms.Terms d = terms.of(deliver);
        assertFalse(d.requiresDepartment());
        assertFalse(d.requiresHospital());
        assertNull(d.degradedReason(), "配置齐全时不该标记回落");
    }

    /* ------------------------------------------------------------------ */

    private static CompanionOrder orderWithSku() {
        CompanionOrder order = new CompanionOrder();
        order.setId(ORDER_ID);
        order.setServiceSkuId(SKU_ID);
        return order;
    }

    private static ServiceSku sku(String code, String requiredNodes, Integer maxDistance) {
        ServiceSku sku = new ServiceSku();
        sku.setId(SKU_ID);
        sku.setSkuCode(code);
        sku.setName(code);
        sku.setRequiredNodes(requiredNodes);
        sku.setCheckinMaxDistanceMeters(maxDistance);
        sku.setStatus(1);
        return sku;
    }
}
