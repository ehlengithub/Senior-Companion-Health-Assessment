package org.company.nianglin.service.support;

import org.company.nianglin.constant.OrderStatus;
import org.company.nianglin.entity.CompanionOrder;

/**
 * 订单状态流转的<b>唯一入口</b>（ADR-0010）。
 *
 * <p>{@code OrderStatus.canTransitTo} 是流转规则的唯一权威，但权威本身不构成保护 ——
 * 只要业务代码能绕开它，转移表就只是一份没人读的文档。本接口把
 * 「合法流转判定 / 角色门禁 / 乐观锁落库 / 流转日志双写」四项
 * <b>结构性绑定</b>在一起：想跳过规则，就必须绕开整个 service，
 * 而那在 code review 里极其显眼。</p>
 *
 * <p><b>业务 Service 的义务</b>（AGENTS.md §4.1）：</p>
 * <ul>
 *   <li>不得 {@code order.setStatus(...)} 改状态；</li>
 *   <li>不得用 {@code orderMapper.updateById(order)} 改状态；</li>
 *   <li>需要改状态时只能调 {@link #transition}。</li>
 * </ul>
 *
 * @author 银龄伴诊团队
 * @see OrderStatus#canTransitTo(OrderStatus)
 */
public interface OrderTransitionService {

    /**
     * 执行一次状态流转，并把日志与订单更新放在同一事务里。
     *
     * @param order    订单实体（方法内会被改状态并落库，调用方不要再自行 update）
     * @param target   目标状态
     * @param operator 操作人上下文
     * @param remark   流转备注，写入状态日志
     * @throws org.company.nianglin.exception.BusinessException 流转不合法时抛出，事务回滚
     */
    void transition(CompanionOrder order, OrderStatus target, Operator operator, String remark);

    /**
     * 只判定、不落库 —— 供需要「先判状态再判归属」的调用方在写操作之前预检。
     *
     * <p>存在的理由是一个具体的体验问题：待接单的订单根本没有陪诊员，
     * 若先判归属会返回 4003「你不是本单陪诊员」，而用户真正需要知道的是
     * 3002「订单还没被接单」。因此某些方法必须先把状态问一遍。
     * 预检与真正落库走的是<b>同一份判定</b>，不会出现两套规则。</p>
     *
     * @param from  当前状态
     * @param target 目标状态
     * @param operator 操作人上下文
     */
    void requireTransitionAllowed(OrderStatus from, OrderStatus target, Operator operator);

    /**
     * 管理员强制改变终态（M9 纠纷处理）。
     *
     * <p>这是<b>明确豁免</b>状态机的独立路径：由 {@link OrderStatus#isAdminForceable()} +
     * {@link OrderStatus#isTerminal()} 承担判定，<b>不得</b>塞进
     * {@code TRANSITIONS}，否则「仅管理员可强制」这一层语义就丢了。</p>
     *
     * @param order   订单实体
     * @param target  目标状态，只允许 COMPLETED / CANCELLED
     * @param adminId 操作管理员 id
     * @param remark  强制原因，写入状态日志的 isForce=1
     */
    void forceTerminal(CompanionOrder order, OrderStatus target, Long adminId, String remark);

    /**
     * 系统身份强制改变终态（定时任务用；closure-2026-11 · P1-1）。
     *
     * <p>与 {@link #forceTerminal} 的判定完全一致，<b>唯一区别是操作人</b>：
     * 管理员路径写 {@code ADMIN}，本路径写 {@code SYSTEM}（operator_id 为 null）。
     * 定时任务不是「某个管理员点的」—— 把系统操作记成管理员操作，审计就失去意义了。</p>
     *
     * @param order  订单实体
     * @param target 目标状态，只允许 COMPLETED / CANCELLED
     * @param remark 强制原因，写入状态日志的 isForce=1
     */
    void forceTerminalAsSystem(CompanionOrder order, OrderStatus target, String remark);

    /**
     * 把一张<b>已在手</b>的订单退回待接单（放回大厅）。
     *
     * <p>这是「回到 {@code PENDING}」这条特殊链路的唯一写入口。它带宽不合法
     * 向前流转，所以不能走 {@link #transition}；但它同样<br/>
     * ① 要收敛履约风险、② 要写状态日志（操作人是 SYSTEM）、
     * ③ 要用条件更新防并发、④ 要清空归属列（否则库里会出现「PENDING 但挂着
     * companion_id」的单，而大厅过滤会漏掉这批单）。</p>
     *
     * <h3>为什么提升到本接口</h3>
     *
     * <p>原先 {@code AdminServiceImpl#releaseOrderToHall} 自己拼了一条 {@code lambdaUpdate}，
     * 状态日志也是手写的 —— 于是 ADR-0010 「订单状态变更唯一入口」在代码里实际有三条写路径，
     * 只有两条走本接口。封禁陪诊员时风险不回落（{@code collapseRiskOnLeavingPending}
     * 不会跑）就是这条旁路的可观察后果。</p>
     *
     * @param order  订单实体（需带 {@code id}、{@code companionId}、当前 {@code status}）
     * @param remark 写进状态日志的原因
     * @return {@code true} 表示已放回大厅；{@code false} 表示并发下已被接走 / 改派，
     *         调用方无需报错（结果一致：这单已不在他名下）
     */
    boolean releaseToHall(CompanionOrder order, String remark);

    /**
     * 操作人上下文。
     *
     * @param userId  操作人 id
     * @param role    操作人角色
     * @param system  是否系统触发（定时任务等）
     */
    record Operator(Long userId, String role, boolean system) {

        public static Operator of(Long userId, String role, boolean system) {
            return new Operator(userId, role, system);
        }
    }
}
