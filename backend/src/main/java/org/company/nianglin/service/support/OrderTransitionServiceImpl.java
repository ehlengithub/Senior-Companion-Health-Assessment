package org.company.nianglin.service.support;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.company.nianglin.common.ResultCode;
import org.company.nianglin.constant.FulfillmentRisk;
import org.company.nianglin.constant.OrderStatus;
import org.company.nianglin.constant.PaymentStatus;
import org.company.nianglin.constant.RoleConstants;
import org.company.nianglin.entity.CompanionOrder;
import org.company.nianglin.entity.CompanionProfile;
import org.company.nianglin.entity.OrderStatusLog;
import org.company.nianglin.entity.SysUser;
import org.company.nianglin.exception.BusinessException;
import org.company.nianglin.mapper.CompanionOrderMapper;
import org.company.nianglin.mapper.CompanionProfileMapper;
import org.company.nianglin.mapper.OrderStatusLogMapper;
import org.company.nianglin.mapper.SysUserMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 订单状态流转单一入口实现（ADR-0010）。
 *
 * <p><b>本类是全项目唯一允许调用 {@link OrderStatus#canTransitTo} 的地方。</b>
 * 收口前该方法在生产代码里零调用，`OrderServiceImpl` 各自硬编码
 * {@code from != X} 守卫共 4 份，判定规则可以被静默破坏而测试全绿。
 * 收口后删 {@code TRANSITIONS} 任一条边，本类的判定即改变行为，
 * 相应测试会失败（ADR-0010 验证标准第 4 条）。</p>
 *
 * @author 银龄伴诊团队
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrderTransitionServiceImpl implements OrderTransitionService {

    private final CompanionOrderMapper orderMapper;
    private final OrderStatusLogMapper statusLogMapper;
    private final CompanionProfileMapper companionProfileMapper;
    private final SysUserMapper sysUserMapper;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void transition(CompanionOrder order, OrderStatus target, Operator operator, String remark) {
        if (order == null) {
            throw new BusinessException(ResultCode.ORDER_NOT_FOUND);
        }
        if (target == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "目标状态不能为空");
        }

        OrderStatus from = OrderStatus.of(order.getStatus());
        if (from == null) {
            // 库里出现转移表之外的状态 = 数据已被绕过入口的路径写脏，
            // 此时任何「合法流转」判断都不可信，直接拒绝而不是猜测。
            throw new BusinessException(ResultCode.ORDER_STATUS_ILLEGAL, "订单状态非法，无法流转");
        }

        requireRoleAllowed(target, operator);
        requireLegalTransition(from, target);

        order.setStatus(target.name());
        // spec §5.3：离开 PENDING 时履约风险回落 NORMAL。
        // 搭在**同一条**乐观锁更新上（不额外发一条 UPDATE）：
        // updateById 只写非空字段，这里置为 NORMAL 即会随本次落库，
        // 与状态变更天然同事务 —— 不存在「状态改了、风险还挂着」的中间态。
        collapseRiskOnLeavingPending(from, target, order);
        // 乐观锁：MyBatis-Plus 生成 WHERE id=? AND version=?，
        // 50 并发抢单只有第 1 个 affectedRows=1，其余为 0。
        int rows = orderMapper.updateById(order);
        if (rows == 0) {
            log.info("状态流转乐观锁未命中（已被抢先） | orderId={} | from={} | to={}",
                    order.getId(), from, target);
            // 并发落败时回什么码，取决于这条流转的业务语义：
            // 接单被抢先 = 3003（单子已被别人接走），取消被抢先 = 3006（已不在待接单）。
            // 统一回 3003 会让「取消失败」被误读成「被抢单」，所以由调用方指定。
            throw new BusinessException(lockConflictCode(target));
        }

        writeLog(order.getId(), from, target, operator, remark, 0);
        log.info("订单状态流转 | orderId={} | {} -> {} | operator={}",
                order.getId(), from, target, operator.userId());
    }

    @Override
    public void requireTransitionAllowed(OrderStatus from, OrderStatus target, Operator operator) {
        if (from == null) {
            throw new BusinessException(ResultCode.ORDER_STATUS_ILLEGAL, "订单状态非法，无法流转");
        }
        requireRoleAllowed(target, operator);
        requireLegalTransition(from, target);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void forceTerminal(CompanionOrder order, OrderStatus target, Long adminId, String remark) {
        forceTerminalInternal(order, target, Operator.of(adminId, RoleConstants.ADMIN, false), remark);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void forceTerminalAsSystem(CompanionOrder order, OrderStatus target, String remark) {
        forceTerminalInternal(order, target, Operator.of(null, RoleConstants.SYSTEM, true), remark);
    }

    /**
     * 退回待接单（放回大厅）。
     *
     * <p>与 P0-1 的改派语义完全一致：都是「{@code PENDING} + {@code companion_id IS NULL}
     * + {@code version + 1}」。两处写法若不一致，系统里会出现两种「PENDING 但有
     * companion_id」的单，大厅过滤会漏掉这批单 —— 比现状更糟。</p>
     *
     * <p>用条件更新而不是先查后写：条件是「仍指派给他 且 仍是已接单 / 服务中」，
     * 并发下已被别人接走或改派的单不会被误改。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public boolean releaseToHall(CompanionOrder order, String remark) {
        if (order == null || order.getId() == null) {
            throw new BusinessException(ResultCode.ORDER_NOT_FOUND);
        }
        OrderStatus from = OrderStatus.of(order.getStatus());
        if (from == null) {
            // 库里出现转移表之外的状态 = 数据已被旁路写脏，不猜测它该怎么回 PENDING
            throw new BusinessException(ResultCode.ORDER_STATUS_ILLEGAL, "订单状态非法，无法退回待接单");
        }
        int rows = orderMapper.update(null, Wrappers.<CompanionOrder>lambdaUpdate()
                .set(CompanionOrder::getStatus, OrderStatus.PENDING.name())
                // 离开 PENDING 时风险已回落，回到 PENDING 时风险重新从 NORMAL 起算：
                // 不显式置值的话会沿用上一轮升级后的等级（可能是 URGENT），
                // 一放回大厅家属就看到一条「等待时间较长」——而它才刚刚产生
                .set(CompanionOrder::getFulfillmentRisk, FulfillmentRisk.NORMAL.name())
                .setSql("companion_id = NULL")
                .setSql("accept_time = NULL")
                .setSql("start_time = NULL")
                .setSql("version = version + 1")
                .eq(CompanionOrder::getId, order.getId())
                .eq(CompanionOrder::getCompanionId, order.getCompanionId())
                .in(CompanionOrder::getStatus,
                        OrderStatus.ACCEPTED.name(), OrderStatus.IN_SERVICE.name()));
        if (rows == 0) {
            log.info("退回待接单未命中（已被接走 / 改派） | orderId={} | companionId={}",
                    order.getId(), order.getCompanionId());
            return false;
        }

        // 与订单更新同事务：日志写失败则状态回滚，不会出现「状态变了但没有解释」
        writeLog(order.getId(), from, OrderStatus.PENDING,
                Operator.of(null, RoleConstants.SYSTEM, true), remark, 1);
        log.info("订单退回待接单 | orderId={} | {} -> PENDING", order.getId(), from);
        return true;
    }

    /**
     * 强制终态的共同实现（管理员路径与系统路径判定完全一致，只有操作人不同）。
     */
    private void forceTerminalInternal(CompanionOrder order, OrderStatus target,
                                       Operator operator, String remark) {
        if (target == null || !target.isAdminForceable()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "只能强制至「已完成」或「已取消」");
        }
        if (order == null) {
            throw new BusinessException(ResultCode.ORDER_NOT_FOUND);
        }
        OrderStatus current = OrderStatus.of(order.getStatus());
        if (current == null) {
            throw new BusinessException(ResultCode.ORDER_STATUS_ILLEGAL);
        }
        if (current.isTerminal()) {
            // 终态对管理员强制同样关闭 —— 与 AGENTS.md §4.1「终态任何路径不得变更」一致
            throw new BusinessException(ResultCode.ORDER_STATUS_ILLEGAL, "该订单已处于终态，不可再变");
        }
        if (current == target) {
            throw new BusinessException(ResultCode.ORDER_STATUS_ILLEGAL);
        }

        // P0-7：无陪诊员的订单不可强制完成。
        // 一张没人接的待接单单被强制完成后会进入 COMPLETED（终态），
        // 而评价要求订单有陪诊员 —— 于是这张单永远停在「已完成」且永远评价不了，
        // 家属看到的是「订单数据异常，请联系管理员」，评价率的分母也从此与它永久不匹配。
        // 家属若确实线下解决了，走强制取消即可（P0-5 的检查也只拦已结算单）。
        // 复用 3002 而不是新增码：message 已直接指向「改用强制取消」这一下一步动作，
        // 前端不需要为一条提示语单独映射错误码。
        if (target == OrderStatus.COMPLETED && order.getCompanionId() == null) {
            throw new BusinessException(ResultCode.ORDER_STATUS_ILLEGAL,
                    "该订单尚无陪诊员，无法强制完成，请改用强制取消");
        }

        // P0-5：已结算的订单不可强制取消。
        // 结算台账只收「已完成 / 已评价」的订单，把一张已结算的单改成 CANCELLED，
        // 它就从台账与导出里凭空消失 —— 而线下已经把钱付出去了，对账时这笔差额无法解释。
        // 管理员须先在结算侧做冲正（本期未实现）才能改订单状态。
        // target = COMPLETED 不受此限制：已完成本身不会让台账消失。
        if (target == OrderStatus.CANCELLED
                && PaymentStatus.SETTLED.name().equals(order.getPaymentStatus())) {
            throw new BusinessException(ResultCode.ORDER_SETTLED_CANNOT_CANCEL);
        }

        order.setStatus(target.name());
        // 取消不清理下游：见 ADR-0023。
        //
        // 强制取消（管理员仲裁 / 订单超时自动取消）与家属自助取消同口径：
        // 打卡、轨迹、聊天、附件、站内信一律保留，数据库也不引入
        // ON DELETE CASCADE —— 取消是纠纷的证据链，不是数据销毁信号。
        // 管理员强制终态同样要收敛风险（spec §5.3 第三行）：
        // 强制完成 / 强制取消也是「离开 PENDING」，风险不该继续挂着
        collapseRiskOnLeavingPending(current, target, order);
        int rows = orderMapper.updateById(order);
        if (rows == 0) {
            throw new BusinessException(ResultCode.CONFLICT, "订单状态已变更，请刷新后重试");
        }

        writeLog(order.getId(), current, target, operator, remark, 1);
        log.info("强制终态 | orderId={} | {} -> {} | 操作人={}({})", order.getId(), current, target,
                operator.role(), operator.userId());
    }

    /**
     * 离开 {@code PENDING} 时把履约风险收敛为 {@link FulfillmentRisk#NORMAL}（spec §5.3）。
     *
     * <p><b>为什么放在流转入口而不是扫描任务</b>：扫描任务只负责升级，
     * 若降级也交给它，就会出现「订单已被接走，但下一轮扫描（5 分钟后）之前
     * 风险仍显示较高」的窗口 —— 而这段时间家属看到的是一条已经不成立的告警。
     * 放在入口意味着风险与状态<b>在同一条 UPDATE 里一起落库</b>，
     * 不存在中间态，也不需要第二个改风险等级的入口。</p>
     *
     * <p>调用方传的是<b>流转前</b>的 {@code from}：只有从 {@code PENDING} 出发的流转
     * 才需要收敛；已接单的订单再流转（服务中 → 已完成）时，风险本就是 NORMAL，
     * 重复置值无害但也无必要。</p>
     */
    private void collapseRiskOnLeavingPending(OrderStatus from, OrderStatus target, CompanionOrder order) {
        if (from != OrderStatus.PENDING || target == OrderStatus.PENDING) {
            return;
        }
        order.setFulfillmentRisk(FulfillmentRisk.NORMAL.name());
    }

    /**
     * 角色门禁：谁可以触发哪个目标状态。
     *
     * <p>AGENTS.md §4.3 的硬约束「老人账号写操作一律 403」在这里落地 ——
     * 放在入口层而不是各 Controller，才不会被新写的端点漏掉。</p>
     */
    private void requireRoleAllowed(OrderStatus target, Operator operator) {
        if (operator == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED);
        }
        if (operator.system()) {
            return;
        }
        if (RoleConstants.ELDER.equals(operator.role())) {
            throw new BusinessException(ResultCode.FORBIDDEN, "老人账号不可执行写操作");
        }
        if (operator.userId() == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED);
        }
        // 目标为已取消时，只允许家属单方取消或管理员强制（后者走 forceTerminal）
        if (target == OrderStatus.CANCELLED && !RoleConstants.FAMILY.equals(operator.role())) {
            throw new BusinessException(ResultCode.ORDER_CANNOT_CANCEL);
        }
    }

    /**
     * 合法流转判定 —— <b>全项目唯一调用 {@code canTransitTo} 的位置</b>。
     *
     * <p>家属取消是独立于正向表的合法路径：{@code TRANSITIONS} 只承载正向流转
     * （见 {@link OrderStatus} 类注释），所以 {@code PENDING → CANCELLED}
     * 必须在此显式放行，而不是往表里塞一条边 —— 否则
     * 「仅管理员可强制进入 CANCELLED」这层语义就丢了。</p>
     */
    private void requireLegalTransition(OrderStatus from, OrderStatus target) {
        if (target == OrderStatus.CANCELLED) {
            // 取消路径优先判定：已取消的订单再次取消要回 3006（不可取消），
            // 而不是被下面的终态守卫拦成 3002 —— 两者对家属是完全不同的提示。
            // 家属看到 3006 才知道「这单已经取消过了」。
            if (from != OrderStatus.PENDING) {
                // 已接单之后不能再由家属单方面取消 —— 陪诊员可能已经在路上，
                // 这种情况要走 M9 的纠纷处理
                throw new BusinessException(ResultCode.ORDER_CANNOT_CANCEL);
            }
            return;
        }
        if (from.isTerminal()) {
            throw new BusinessException(ResultCode.ORDER_STATUS_ILLEGAL,
                    "「" + from.getLabel() + "」是终态，不可再流转");
        }
        if (from == target) {
            throw new BusinessException(ResultCode.ORDER_STATUS_ILLEGAL);
        }
        if (!from.canTransitTo(target)) {
            // ★ 权威判定：转移表说不行就是不行，跳级 / 回退在此被拦下
            throw new BusinessException(ResultCode.ORDER_STATUS_ILLEGAL);
        }
    }

    /** 乐观锁落败时的业务码：取消回 3006，其余（接单等）回 3003 */
    private ResultCode lockConflictCode(OrderStatus target) {
        return target == OrderStatus.CANCELLED
                ? ResultCode.ORDER_CANNOT_CANCEL
                : ResultCode.ORDER_ALREADY_TAKEN;
    }

    /** 流转日志双写：与订单更新同事务，异常一并回滚 */
    private void writeLog(Long orderId, OrderStatus from, OrderStatus to,
                          Operator operator, String remark, int isForce) {
        OrderStatusLog row = new OrderStatusLog();
        row.setOrderId(orderId);
        row.setFromStatus(from == null ? null : from.name());
        row.setToStatus(to.name());
        row.setOperatorId(operator == null ? null : operator.userId());
        row.setOperatorName(operator == null ? null : resolveOperatorName(operator));
        row.setOperatorRole(operator == null || operator.system()
                ? RoleConstants.SYSTEM : operator.role());
        row.setRemark(remark);
        row.setIsForce(isForce);
        row.setOperateTime(LocalDateTime.now());
        statusLogMapper.insert(row);
    }

    /**
     * 操作人显示名：陪诊员取资质快照里的真实姓名，其余取昵称，都没有再退到用户名。
     *
     * <p>在这里定格成快照，之后操作人改名不会篡改历史记录。</p>
     */
    private String resolveOperatorName(Operator operator) {
        // 系统操作没有用户可查（operator_id 为 null），
        // 直接给一个固定显示名，免得去查一个空 id 查出 null 来。
        if (operator.system()) {
            return "系统";
        }
        if (RoleConstants.COMPANION.equals(operator.role())) {
            // 与 OrderServiceImpl#findCompanionProfile 保持同一套查询语义
            // （按 userId 查资质快照，取最早一条），避免日志里的姓名与其它地方对不上。
            // 刻意不用 selectOne：多行会抛 TooManyResultsException，把「数据脏了」
            // 升级成「接口 500」；LIMIT 1 则只要首行，不必把全部资质行拉进内存
            List<CompanionProfile> list = companionProfileMapper.selectList(
                    Wrappers.<CompanionProfile>lambdaQuery()
                            .eq(CompanionProfile::getUserId, operator.userId())
                            .orderByAsc(CompanionProfile::getId)
                            .last("LIMIT 1"));
            if (list != null && !list.isEmpty() && StringUtils.hasText(list.get(0).getRealName())) {
                return list.get(0).getRealName();
            }
        }
        SysUser user = sysUserMapper.selectById(operator.userId());
        if (user == null) {
            return null;
        }
        if (StringUtils.hasText(user.getRealName())) {
            return user.getRealName();
        }
        return user.getNickname();
    }
}
