package org.company.nianglin.service;

import org.company.nianglin.constant.MessageType;
import org.company.nianglin.constant.OrderStatus;
import org.company.nianglin.constant.RoleConstants;
import org.company.nianglin.entity.CompanionOrder;
import org.company.nianglin.entity.ElderProfile;
import org.company.nianglin.mapper.CompanionOrderMapper;
import org.company.nianglin.mapper.ElderProfileMapper;
import org.company.nianglin.security.LoginUser;
import org.company.nianglin.service.impl.ElderSosServiceImpl;
import org.company.nianglin.util.MessageTemplateUtil;
import org.company.nianglin.vo.SosNotifyVO;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("老人一键 SOS 通知服务单元测试")
class ElderSosServiceTest {

    @Mock
    private ElderProfileMapper elderProfileMapper;

    @Mock
    private CompanionOrderMapper orderMapper;

    @Mock
    private MessageService messageService;

    @InjectMocks
    private ElderSosServiceImpl elderSosService;

    @BeforeEach
    void setUpAuth() {
        LoginUser elderUser = new LoginUser(201L, "elder_zhang", RoleConstants.ELDER, 1, "jti-sos-test", 0L);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(elderUser, null, List.of()));
    }

    @AfterEach
    void clearAuth() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("有在途订单：优先按 IN_SERVICE 通知陪诊员、姓名脱敏、同陪诊员去重")
    @SuppressWarnings("unchecked")
    void triggerSosShouldNotifyActiveCompanionsWithMaskAndDedup() {
        ElderProfile profile = new ElderProfile();
        profile.setId(401L);
        profile.setUserId(201L);
        profile.setName("张德海");
        when(elderProfileMapper.selectOne(any())).thenReturn(profile);

        CompanionOrder acceptedOrder = new CompanionOrder();
        acceptedOrder.setId(1001L);
        acceptedOrder.setOrderNo("NL202612020001");
        acceptedOrder.setCompanionId(301L);
        acceptedOrder.setStatus(OrderStatus.ACCEPTED.name());
        acceptedOrder.setVisitTime(LocalDateTime.of(2026, 12, 2, 14, 0));

        CompanionOrder inServiceOrder = new CompanionOrder();
        inServiceOrder.setId(1002L);
        inServiceOrder.setOrderNo("NL202612020002");
        inServiceOrder.setCompanionId(301L);
        inServiceOrder.setStatus(OrderStatus.IN_SERVICE.name());
        inServiceOrder.setVisitTime(LocalDateTime.of(2026, 12, 2, 10, 0));

        when(orderMapper.selectList(any())).thenReturn(List.of(acceptedOrder, inServiceOrder));

        SosNotifyVO vo = elderSosService.triggerSos();

        assertEquals(1, vo.getNotifiedCount());
        assertEquals("NL202612020002", vo.getOrderNo());
        assertNotNull(vo.getTriggeredAt());

        ArgumentCaptor<Map<String, Object>> paramsCaptor = ArgumentCaptor.forClass(Map.class);
        verify(messageService).send(eq(301L), eq(MessageType.ELDER_SOS), eq(1002L), paramsCaptor.capture());

        Map<String, Object> sentParams = paramsCaptor.getValue();
        assertEquals("张*海", sentParams.get("elderName"));
        assertEquals("NL202612020002", sentParams.get("orderNo"));

        String rendered = MessageTemplateUtil.content(MessageType.ELDER_SOS, sentParams);
        assertTrue(rendered.contains("张*海"));
        assertTrue(rendered.contains("NL202612020002"));
        assertEquals("/companion/execute/1002", MessageTemplateUtil.linkUrl(MessageType.ELDER_SOS, 1002L));
    }

    @Test
    @DisplayName("无在途订单：返回 notifiedCount=0 且不发送站内信")
    void triggerSosWithoutActiveOrdersShouldReturnZero() {
        ElderProfile profile = new ElderProfile();
        profile.setId(401L);
        profile.setUserId(201L);
        profile.setName("张德海");
        when(elderProfileMapper.selectOne(any())).thenReturn(profile);
        when(orderMapper.selectList(any())).thenReturn(List.of());

        SosNotifyVO vo = elderSosService.triggerSos();

        assertEquals(0, vo.getNotifiedCount());
        assertNull(vo.getOrderNo());
        verify(messageService, never()).send(any(), any(), any(), any());
    }

    @Test
    @DisplayName("老人未建档：返回 notifiedCount=0 且不查询订单")
    void triggerSosWithoutProfileShouldReturnZero() {
        when(elderProfileMapper.selectOne(any())).thenReturn(null);

        SosNotifyVO vo = elderSosService.triggerSos();

        assertEquals(0, vo.getNotifiedCount());
        assertNull(vo.getOrderNo());
        verify(orderMapper, never()).selectList(any());
        verify(messageService, never()).send(any(), any(), any(), any());
    }
}
