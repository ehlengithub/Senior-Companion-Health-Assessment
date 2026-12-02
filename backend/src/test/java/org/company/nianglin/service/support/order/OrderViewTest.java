package org.company.nianglin.service.support.order;

import org.company.nianglin.entity.CompanionOrder;
import org.company.nianglin.entity.CompanionProfile;
import org.company.nianglin.entity.ElderProfile;
import org.company.nianglin.mapper.CompanionProfileMapper;
import org.company.nianglin.mapper.OrderReadMapper;
import org.company.nianglin.service.support.UserNameResolver;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * {@link OrderView} 的口径测试。
 *
 * <p>加深前这段逻辑写在五个装配器里，谁也说不清「哪一处才是对的」。
 * 用例因此集中在两件事上：<b>姓名形态由调用方显式声明</b>、
 * <b>查库次数不随行数增长</b>。</p>
 */
@DisplayName("订单读取口径")
class OrderViewTest {

    private static final Long ORDER_ID = 1001L;
    private static final Long ELDER_ID = 501L;
    private static final Long FAMILY_ID = 300L;
    private static final Long COMPANION_ID = 401L;

    @Mock
    private OrderReadMapper orderReadMapper;

    @Mock
    private CompanionProfileMapper companionProfileMapper;

    @Mock
    private UserNameResolver userNameResolver;

    private OrderView orderView;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        orderView = new OrderView(orderReadMapper, companionProfileMapper, userNameResolver);
    }

    /* ------------------------------------------------------------------ */
    /* 姓名形态                                                            */
    /* ------------------------------------------------------------------ */

    @Test
    @DisplayName("MASKED → 老人与陪诊员姓名都脱敏")
    void maskedStyleShouldMaskBothNames() {
        given(orderReadMapper.selectEldersIgnoringLogicDelete(any())).willReturn(List.of(elder("张德海")));
        given(userNameResolver.resolveAll(any())).willReturn(Map.of(COMPANION_ID, "李建军"));

        OrderView.Batch batch = orderView.load(List.of(order()));

        assertEquals("张*海", batch.elderName(order(), OrderView.NameStyle.MASKED));
        assertEquals("李*军", batch.companionName(order(), OrderView.NameStyle.MASKED));
    }

    @Test
    @DisplayName("FULL → 详情口径返回全名（唯一豁免口，需在台账登记）")
    void fullStyleShouldReturnRawNames() {
        given(orderReadMapper.selectEldersIgnoringLogicDelete(any())).willReturn(List.of(elder("张德海")));
        given(userNameResolver.resolveAll(any())).willReturn(Map.of(COMPANION_ID, "李建军"));

        OrderView.Batch batch = orderView.load(List.of(order()));

        assertEquals("张德海", batch.elderName(order(), OrderView.NameStyle.FULL));
        assertEquals("李建军", batch.companionName(order(), OrderView.NameStyle.FULL));
    }

    @Test
    @DisplayName("陪诊员姓名优先取资质档案 real_name（权威值），档案缺失才回落 resolver")
    void companionNameShouldPreferProfileRealName() {
        given(orderReadMapper.selectEldersIgnoringLogicDelete(any())).willReturn(List.of());
        given(companionProfileMapper.selectList(any())).willReturn(List.of(profile("李建军")));
        given(userNameResolver.resolveAll(any())).willReturn(Map.of(COMPANION_ID, "小李"));

        OrderView.Batch batch = orderView.load(List.of(order()));

        assertEquals("李*军", batch.companionName(order(), OrderView.NameStyle.MASKED),
                "档案里的真实姓名经过资质审核，比用户自改的昵称权威");
    }

    @Test
    @DisplayName("资质档案缺失时回落 resolver 的显示名，而不是返回 null")
    void companionNameShouldFallBackToResolver() {
        given(orderReadMapper.selectEldersIgnoringLogicDelete(any())).willReturn(List.of());
        given(companionProfileMapper.selectList(any())).willReturn(List.of());
        given(userNameResolver.resolveAll(any())).willReturn(Map.of(COMPANION_ID, "小李"));

        OrderView.Batch batch = orderView.load(List.of(order()));

        assertEquals("小*", batch.companionName(order(), OrderView.NameStyle.MASKED));
    }

    @Test
    @DisplayName("未接单时陪诊员姓名为 null，不去查任何姓名")
    void pendingOrderShouldNotResolveCompanionName() {
        CompanionOrder order = order();
        order.setCompanionId(null);
        given(orderReadMapper.selectEldersIgnoringLogicDelete(any())).willReturn(List.of());

        OrderView.Batch batch = orderView.load(List.of(order));

        assertNull(batch.companionName(order, OrderView.NameStyle.MASKED));
        verify(userNameResolver, never()).resolveAll(any());
    }

    /* ------------------------------------------------------------------ */
    /* 年龄                                                                */
    /* ------------------------------------------------------------------ */

    @Test
    @DisplayName("年龄由出生日期算；出生日期缺失返回 null 而不是 0")
    void ageShouldBeNullWhenBirthDateMissing() {
        ElderProfile withBirth = elder(ELDER_ID, "张德海");
        withBirth.setBirthDate(LocalDate.now().minusYears(82));
        ElderProfile withoutBirth = elder(ELDER_ID + 1, "王大海");

        given(orderReadMapper.selectEldersIgnoringLogicDelete(any()))
                .willReturn(List.of(withBirth, withoutBirth));

        OrderView.Batch batch = orderView.load(List.of(order()));
        assertEquals(82, batch.elderAge(order()));

        CompanionOrder other = order();
        other.setElderId(ELDER_ID + 1);
        assertNull(batch.elderAge(other));
    }

    @Test
    @DisplayName("档案已被逻辑删除（查不到行）时姓名与年龄都是 null，不伪造空串 / 0")
    void missingElderShouldYieldNull() {
        given(orderReadMapper.selectEldersIgnoringLogicDelete(any())).willReturn(List.of());

        OrderView.Batch batch = orderView.load(List.of(order()));

        assertNull(batch.elderName(order(), OrderView.NameStyle.FULL));
        assertNull(batch.elderAge(order()));
    }

    /* ------------------------------------------------------------------ */
    /* 批量口径                                                            */
    /* ------------------------------------------------------------------ */

    @Test
    @DisplayName("一页 N 条只查一次老人档案、一次姓名（查库次数不随行数增长）")
    void shouldBatchLoadOncePerPage() {
        given(orderReadMapper.selectEldersIgnoringLogicDelete(any())).willReturn(List.of(elder("张德海")));
        given(userNameResolver.resolveAll(any())).willReturn(Map.of(COMPANION_ID, "李建军"));

        OrderView.Batch batch = orderView.load(List.of(order(), order(), order()));

        // 三次取值只触发一次批量解析
        batch.companionName(order(), OrderView.NameStyle.MASKED);
        batch.companionName(order(), OrderView.NameStyle.MASKED);
        batch.companionName(order(), OrderView.NameStyle.MASKED);

        verify(orderReadMapper).selectEldersIgnoringLogicDelete(any());
    }

    @Test
    @DisplayName("空页不查库")
    void emptyPageShouldNotTouchDatabase() {
        OrderView.Batch batch = orderView.load(List.of());

        assertNull(batch.elderName(order(), OrderView.NameStyle.MASKED));
        verify(orderReadMapper, never()).selectEldersIgnoringLogicDelete(any());
        verify(userNameResolver, never()).resolveAll(any());
    }

    /* ------------------------------------------------------------------ */

    private static CompanionOrder order() {
        CompanionOrder order = new CompanionOrder();
        order.setId(ORDER_ID);
        order.setElderId(ELDER_ID);
        order.setFamilyId(FAMILY_ID);
        order.setCompanionId(COMPANION_ID);
        return order;
    }

    private static ElderProfile elder(String name) {
        return elder(ELDER_ID, name);
    }

    private static ElderProfile elder(Long id, String name) {
        ElderProfile elder = new ElderProfile();
        elder.setId(id);
        elder.setName(name);
        return elder;
    }

    private static CompanionProfile profile(String realName) {
        CompanionProfile profile = new CompanionProfile();
        profile.setUserId(COMPANION_ID);
        profile.setRealName(realName);
        return profile;
    }
}
