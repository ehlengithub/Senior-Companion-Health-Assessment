package org.company.nianglin.vo;

import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;
import lombok.experimental.Accessors;

import java.time.LocalDateTime;

/**
 * 老人一键 SOS 通知回执（{@code POST /api/message/sos}）。
 *
 * @author 银龄伴诊团队
 */
@Data
@Accessors(chain = true)
@Schema(description = "老人一键紧急求助通知结果")
public class SosNotifyVO {

    @Schema(description = "已成功通知的在途陪诊员人数；为 0 表示当前无进行中/已接单陪诊订单", example = "1")
    private int notifiedCount;

    @Schema(description = "关联的首笔在途陪诊订单号；无在途订单时为 null", example = "NL202612020001")
    private String orderNo;

    @Schema(description = "服务端记录的触发时间", example = "2026-12-02 16:50:00")
    private LocalDateTime triggeredAt;

    public static SosNotifyVO of(int notifiedCount, String orderNo, LocalDateTime triggeredAt) {
        return new SosNotifyVO()
                .setNotifiedCount(notifiedCount)
                .setOrderNo(orderNo)
                .setTriggeredAt(triggeredAt);
    }
}
