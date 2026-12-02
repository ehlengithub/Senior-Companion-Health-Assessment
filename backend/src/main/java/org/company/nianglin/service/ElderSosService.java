package org.company.nianglin.service;

import org.company.nianglin.vo.SosNotifyVO;

/**
 * 老人一键 SOS 紧急求助通知服务。
 *
 * <p>复用既有站内信（{@code internal_message}）与 SSE 实时推送通道（{@code /sse/message}），
 * 不新增数据库表，仅向当前老人处于 {@code IN_SERVICE} / {@code ACCEPTED} 状态的接单陪诊员发出即时提醒。</p>
 *
 * @author 银龄伴诊团队
 */
public interface ElderSosService {

    /**
     * 当前登录老人发起一次紧急求助，通知在途陪诊员。
     *
     * @return 实际通知到的陪诊员人数、首笔关联订单号及服务端触发时间
     */
    SosNotifyVO triggerSos();
}
