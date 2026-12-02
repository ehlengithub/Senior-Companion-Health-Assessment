package org.company.nianglin.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.company.nianglin.constant.MessageType;
import org.company.nianglin.constant.OrderStatus;
import org.company.nianglin.entity.CompanionOrder;
import org.company.nianglin.entity.ElderProfile;
import org.company.nianglin.mapper.CompanionOrderMapper;
import org.company.nianglin.mapper.ElderProfileMapper;
import org.company.nianglin.security.LoginUser;
import org.company.nianglin.security.SecurityUtils;
import org.company.nianglin.service.ElderSosService;
import org.company.nianglin.service.MessageService;
import org.company.nianglin.util.MaskUtil;
import org.company.nianglin.vo.SosNotifyVO;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 老人一键 SOS 紧急求助通知服务实现。
 *
 * <p>通知范围：当前登录老人档案下状态为 {@code IN_SERVICE} 或 {@code ACCEPTED} 且已分配陪诊员的订单。
 * 同一陪诊员若同时承接该老人多笔订单，按 {@code companionId} 去重，优先附带 {@code IN_SERVICE} 订单号。</p>
 *
 * @author 银龄伴诊团队
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ElderSosServiceImpl implements ElderSosService {

    private final ElderProfileMapper elderProfileMapper;
    private final CompanionOrderMapper orderMapper;
    private final MessageService messageService;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public SosNotifyVO triggerSos() {
        LoginUser me = SecurityUtils.currentUser();
        LocalDateTime now = LocalDateTime.now();

        ElderProfile elder = elderProfileMapper.selectOne(Wrappers.<ElderProfile>lambdaQuery()
                .eq(ElderProfile::getUserId, me.userId())
                .select(ElderProfile::getId, ElderProfile::getName)
                .last("LIMIT 1"));
        if (elder == null) {
            log.info("老人一键 SOS：未查到老人档案，仅本机响铃 | userId={}", me.userId());
            return SosNotifyVO.of(0, null, now);
        }

        List<CompanionOrder> activeOrders = orderMapper.selectList(Wrappers.<CompanionOrder>lambdaQuery()
                .eq(CompanionOrder::getElderId, elder.getId())
                .in(CompanionOrder::getStatus, OrderStatus.IN_SERVICE.name(), OrderStatus.ACCEPTED.name())
                .isNotNull(CompanionOrder::getCompanionId)
                .select(CompanionOrder::getId, CompanionOrder::getOrderNo,
                        CompanionOrder::getCompanionId, CompanionOrder::getStatus,
                        CompanionOrder::getVisitTime));

        if (activeOrders.isEmpty()) {
            log.info("老人一键 SOS：当前无在途陪诊订单 | elderId={}", elder.getId());
            return SosNotifyVO.of(0, null, now);
        }

        // 服务中（IN_SERVICE）优先于已接单（ACCEPTED），同状态按就诊时间倒序
        List<CompanionOrder> sorted = activeOrders.stream()
                .sorted(Comparator
                        .comparingInt((CompanionOrder o) -> OrderStatus.IN_SERVICE.name().equals(o.getStatus()) ? 0 : 1)
                        .thenComparing(CompanionOrder::getVisitTime, Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();

        String maskedElderName = MaskUtil.name(elder.getName());
        Set<Long> notifiedCompanions = new HashSet<>();
        String primaryOrderNo = null;

        for (CompanionOrder order : sorted) {
            Long companionId = order.getCompanionId();
            if (companionId == null || !notifiedCompanions.add(companionId)) {
                continue;
            }
            Map<String, Object> params = new HashMap<>(4);
            params.put("elderName", maskedElderName);
            params.put("orderNo", order.getOrderNo());
            messageService.send(companionId, MessageType.ELDER_SOS, order.getId(), params);
            if (primaryOrderNo == null) {
                primaryOrderNo = order.getOrderNo();
            }
        }

        log.info("老人一键 SOS 已通知陪诊员 | elderId={} | notifiedCount={} | primaryOrderNo={}",
                elder.getId(), notifiedCompanions.size(), primaryOrderNo);
        return SosNotifyVO.of(notifiedCompanions.size(), primaryOrderNo, now);
    }
}
