package org.company.nianglin.service;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.company.nianglin.common.ResultCode;
import org.company.nianglin.config.FulfillmentProperties;
import org.company.nianglin.config.MatchingProperties;
import org.company.nianglin.constant.AuditStatus;
import org.company.nianglin.constant.CheckinNode;
import org.company.nianglin.constant.OrderStatus;
import org.company.nianglin.constant.PaymentStatus;
import org.company.nianglin.constant.RoleConstants;
import org.company.nianglin.dto.OrderCompleteDTO;
import org.company.nianglin.entity.CompanionOrder;
import org.company.nianglin.entity.CompanionProfile;
import org.company.nianglin.entity.OrderCheckin;
import org.company.nianglin.entity.ServiceSku;
import org.company.nianglin.exception.BusinessException;
import org.company.nianglin.mapper.CompanionOrderMapper;
import org.company.nianglin.mapper.OrderReadMapper;
import org.company.nianglin.mapper.CompanionProfileMapper;
import org.company.nianglin.mapper.OrderCheckinMapper;
import org.company.nianglin.mapper.OrderStatusLogMapper;
import org.company.nianglin.mapper.ServiceSkuMapper;
import org.company.nianglin.mapper.SysUserMapper;
import org.company.nianglin.security.LoginUser;
import org.company.nianglin.service.support.UserNameResolver;
import org.company.nianglin.service.support.order.OrderNoGenerator;
import org.company.nianglin.service.support.order.OrderView;
import org.company.nianglin.service.impl.OrderServiceImpl;
import org.company.nianglin.service.support.OrderTransitionService;
import org.company.nianglin.service.support.OrderTransitionServiceImpl;
import org.company.nianglin.support.MybatisLambdaCache;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * P0-3 · 完成服务须有打卡留痕。
 *
 * <p>陪诊员接单之后可以直接「完成服务」把订单结束，一个打卡都不做 ——
 * 订单变成「已完成」，家属能去评价，而打卡表、轨迹表、服务照片全是空的。
 * 更要紧的是订单一旦完成就<b>再也补不了打卡</b>（打卡要求订单处于已接单或服务中），
 * 事后要证明「确实到院了、确实取药了」，系统里没有任何证据。</p>
 *
 * <p>本类锁定：完成前必须有 {@code ARRIVE} / {@code FINISH} 打卡；
 * 出发打卡不算；开关可关；校验失败时不得写入任何状态变更。</p>
 *
 * @author 银龄伴诊团队
 * @since closure-2026-11
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("P0-3 · 完成服务须有打卡留痕")
class OrderCompleteCheckinTest {

    private static final Long COMPANION_ID = 301L;
    private static final Long FAMILY_ID = 101L;
    private static final Long ORDER_ID = 2001L;
    private static final Long SKU_ID = 1L;
    /** 全程陪诊：6 个节点全要 */
    private static final String ESCORT_REQUIRED =
            "DEPART,ARRIVE,IN_CONSULT,TAKE_MEDICINE,LEAVE,FINISH";
    /** 代办类：只要 出发/到院/完成 */
    private static final String PICKUP_REQUIRED = "DEPART,ARRIVE,FINISH";

    @Mock
    private CompanionOrderMapper orderMapper;

    @Mock
    private OrderStatusLogMapper statusLogMapper;

    @Mock
    private CompanionProfileMapper companionProfileMapper;

    @Mock
    private SysUserMapper sysUserMapper;

    @Mock
    private MessageService messageService;

    @Mock
    private OrderFeeItemService orderFeeItemService;

    @Mock
    private OrderCheckinMapper orderCheckinMapper;

    @Mock
    private OrderReadMapper orderReadMapper;

    @Mock
    private UserNameResolver userNameResolver;

    /** 订单读取口径（ADR-0025 收口） */
    private OrderView orderView;

    /** 发号器（ADR-0025 收口）——下单要发订单号 */
    private OrderNoGenerator orderNoGenerator;

    @Mock
    private ServiceSkuService serviceSkuService;

    @Mock
    private ServiceSkuMapper serviceSkuMapper;

    private OrderServiceImpl orderService;

    @BeforeEach
    void setUp() {
        MybatisLambdaCache.warmUp();
        // 本类用例不触发发号，发号器给 null 即可
        orderNoGenerator = null;
        orderView = new OrderView(orderReadMapper, companionProfileMapper, userNameResolver);
        loginAsCompanion();

        OrderTransitionService transitionService = new OrderTransitionServiceImpl(
                orderMapper, statusLogMapper, companionProfileMapper, sysUserMapper);
        orderService = new OrderServiceImpl(orderMapper, statusLogMapper, null,
                null, companionProfileMapper, sysUserMapper, null,
                null, messageService, null, new ObjectMapper(),
                transitionService, orderFeeItemService, null, new FulfillmentProperties(),
                null, new MatchingProperties(), orderCheckinMapper,
                // ADR-0025 服务 SKU：本类自己 provide，见下方 SKU 用例
                serviceSkuService, orderView,
                new org.company.nianglin.service.support.sku.ServiceSkuTerms(serviceSkuMapper, 2000), orderNoGenerator);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("没有任何打卡时完成 → 3012，且不写入任何状态变更")
    void completeWithoutCheckinShouldBeRejected() {
        givenCompanionAndOrder(ESCORT_REQUIRED);
        given(orderCheckinMapper.selectList(any())).willReturn(List.of());

        BusinessException ex = assertThrows(BusinessException.class,
                () -> orderService.complete(ORDER_ID, new OrderCompleteDTO()));

        assertEquals(ResultCode.ORDER_CHECKIN_REQUIRED.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("打卡"), "提示要指向下一步动作：" + ex.getMessage());
        verify(orderMapper, never()).updateById(any(CompanionOrder.class));
    }

    @Test
    @DisplayName("只有「出发」打卡时完成仍 → 3012（凭证链不能断在关键节点，不是「有打卡就过」）")
    void completeWithOnlyDepartCheckinShouldBeRejected() {
        givenCompanionAndOrder(ESCORT_REQUIRED);
        given(orderCheckinMapper.selectList(any()))
                .willReturn(List.of(checkin(CheckinNode.DEPART)));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> orderService.complete(ORDER_ID, new OrderCompleteDTO()));

        // 动态文案必须点出「缺哪几个」，而不是一句笼统的「请先打卡」
        assertTrue(ex.getMessage().contains("到院"), "缺失节点要写进文案：" + ex.getMessage());
        assertTrue(ex.getMessage().contains("完成"), "缺失节点要写进文案：" + ex.getMessage());
    }

    @Test
    @DisplayName("必填节点集从 SKU 读：查询条件必须是该 SKU 的 required_nodes，不是写死的两节点")
    void requiredNodesShouldComeFromSku() {
        // 代办类（代取报告）只要求 出发/到院/完成 —— 不得再查「就诊中」「取药」
        givenCompanionAndOrder(PICKUP_REQUIRED);
        given(orderCheckinMapper.selectList(any())).willReturn(List.of());

        assertThrows(BusinessException.class,
                () -> orderService.complete(ORDER_ID, new OrderCompleteDTO()));

        ArgumentCaptor<Wrapper<OrderCheckin>> captor = wrapperCaptor();
        verify(orderCheckinMapper).selectList(captor.capture());
        AbstractWrapper<?, ?, ?> wrapper = (AbstractWrapper<?, ?, ?>) captor.getValue();
        // 先渲染一次 SQL —— MyBatis-Plus 的 IN 条件值是在渲染时才写进参数表的
        wrapper.getSqlSegment();
        String nodes = String.valueOf(wrapper.getParamNameValuePairs().values());
        assertTrue(nodes.contains("DEPART"), "代办单必须先「出发」：" + nodes);
        assertTrue(nodes.contains("ARRIVE"), "代办单必须「到达」：" + nodes);
        assertTrue(nodes.contains("FINISH"), "代办单必须「完成」：" + nodes);
        assertTrue(!nodes.contains("IN_CONSULT"), "代办没有就诊行为：" + nodes);
        assertTrue(!nodes.contains("TAKE_MEDICINE"), "代办不打卡取药：" + nodes);
    }

    @Test
    @DisplayName("全程陪诊只打了 3 个代办节点 → 3012（不能拿代办口径完结陪诊单）")
    void escortRequiresAllNodes() {
        givenCompanionAndOrder(ESCORT_REQUIRED);
        // 只打了代办那三个节点
        given(orderCheckinMapper.selectList(any())).willReturn(List.of(
                checkin(CheckinNode.DEPART), checkin(CheckinNode.ARRIVE), checkin(CheckinNode.FINISH)));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> orderService.complete(ORDER_ID, new OrderCompleteDTO()));

        assertEquals(ResultCode.ORDER_CHECKIN_REQUIRED.getCode(), ex.getCode());
        assertTrue(ex.getMessage().contains("就诊中"), "缺的节点要写进文案：" + ex.getMessage());
    }

    @Test
    @DisplayName("代办单只打 出发/到院/完成 → 完成成功")
    void pickupOrderWithRequiredNodesShouldSucceed() {
        givenCompanionAndOrder(PICKUP_REQUIRED);
        given(orderCheckinMapper.selectList(any())).willReturn(List.of(
                checkin(CheckinNode.DEPART), checkin(CheckinNode.ARRIVE), checkin(CheckinNode.FINISH)));
        given(orderMapper.updateById(any(CompanionOrder.class))).willReturn(1);

        var result = orderService.complete(ORDER_ID, new OrderCompleteDTO());

        assertEquals(OrderStatus.COMPLETED.name(), result.getStatus());
    }

    @Test
    @DisplayName("开关关闭时无打卡也能完成（历史数据回填与应急降级）")
    void completeShouldPassWhenCheckinCheckDisabled() {
        ReflectionTestUtils.setField(orderService, "requireCheckinOnComplete", Boolean.FALSE);
        givenCompanionAndOrder(ESCORT_REQUIRED);
        given(orderMapper.updateById(any(CompanionOrder.class))).willReturn(1);

        var result = orderService.complete(ORDER_ID, new OrderCompleteDTO());

        assertEquals(OrderStatus.COMPLETED.name(), result.getStatus());
        verify(orderCheckinMapper, never()).selectList(any());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private ArgumentCaptor<Wrapper<org.company.nianglin.entity.OrderCheckin>> wrapperCaptor() {
        return (ArgumentCaptor) ArgumentCaptor.forClass(Wrapper.class);
    }

    private void givenCompanionAndOrder(String requiredNodes) {
        given(companionProfileMapper.selectList(any()))
                .willReturn(List.of(companionProfile()));
        given(orderMapper.selectById(ORDER_ID)).willReturn(inServiceOrder());
        boolean escort = ESCORT_REQUIRED.equals(requiredNodes);
        ServiceSku sku = new ServiceSku();
        sku.setId(SKU_ID);
        sku.setSkuCode(escort ? "ESCORT" : "PICKUP_REPORT");
        sku.setName(escort ? "全程陪诊" : "代取报告");
        sku.setRequiredNodes(requiredNodes);
        sku.setStatus(1);
        // lenient：开关关闭的那条用例根本不会走到 SKU 查询
        lenient().when(serviceSkuMapper.selectById(SKU_ID)).thenReturn(sku);
    }

    private static OrderCheckin checkin(CheckinNode node) {
        OrderCheckin row = new OrderCheckin();
        row.setOrderId(ORDER_ID);
        row.setNode(node.name());
        row.setNodeSort(node.getSort());
        return row;
    }

    private CompanionOrder inServiceOrder() {
        CompanionOrder order = new CompanionOrder();
        order.setId(ORDER_ID);
        order.setOrderNo("NL20260915000001");
        order.setFamilyId(FAMILY_ID);
        order.setCompanionId(COMPANION_ID);
        order.setStatus(OrderStatus.IN_SERVICE.name());
        order.setServiceSkuId(SKU_ID);
        order.setServiceType("ESCORT");
        order.setFee(new BigDecimal("128.00"));
        order.setPaymentStatus(PaymentStatus.UNPAID.name());
        order.setVersion(0);
        return order;
    }

    private CompanionProfile companionProfile() {
        CompanionProfile profile = new CompanionProfile();
        profile.setId(601L);
        profile.setUserId(COMPANION_ID);
        profile.setRealName("李建军");
        profile.setAuditStatus(AuditStatus.APPROVED.name());
        return profile;
    }

    private void loginAsCompanion() {
        LoginUser loginUser = new LoginUser(COMPANION_ID, "companion", RoleConstants.COMPANION, 0, "jti",
                System.currentTimeMillis() + 60000);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(loginUser, null, loginUser.authorities()));
    }
}
