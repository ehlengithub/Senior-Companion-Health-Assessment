package org.company.nianglin.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.company.nianglin.common.PageResult;
import org.company.nianglin.common.ResultCode;
import org.company.nianglin.constant.AccountStatus;
import org.company.nianglin.constant.ActiveOrderAction;
import org.company.nianglin.constant.AuditStatus;
import org.company.nianglin.constant.ComplaintStatus;
import org.company.nianglin.constant.FulfillmentEventType;
import org.company.nianglin.constant.FulfillmentRisk;
import org.company.nianglin.constant.MessageType;
import org.company.nianglin.constant.OperTargetType;
import org.company.nianglin.constant.OperType;
import org.company.nianglin.constant.OrderStatus;
import org.company.nianglin.constant.RoleConstants;
import org.company.nianglin.constant.TriggerSource;
import org.company.nianglin.constant.WorkStatus;
import org.company.nianglin.dto.AdminAuditQuery;
import org.company.nianglin.dto.AdminComplaintQuery;
import org.company.nianglin.dto.AdminOrderQuery;
import org.company.nianglin.dto.AdminReviewQuery;
import org.company.nianglin.dto.AdminUserQuery;
import org.company.nianglin.dto.ArbitrateDTO;
import org.company.nianglin.dto.AuditDecisionDTO;
import org.company.nianglin.dto.CertificateItem;
import org.company.nianglin.dto.ComplaintHandleDTO;
import org.company.nianglin.dto.FulfillmentRiskQuery;
import org.company.nianglin.dto.OperLogQuery;
import org.company.nianglin.dto.OrderReassignDTO;
import org.company.nianglin.dto.ResetPasswordDTO;
import org.company.nianglin.dto.UserDisableDTO;
import org.company.nianglin.dto.UserEnableDTO;
import org.company.nianglin.entity.AdminOperLog;
import org.company.nianglin.entity.CompanionAuditRecord;
import org.company.nianglin.entity.CompanionOrder;
import org.company.nianglin.entity.CompanionProfile;
import org.company.nianglin.entity.Complaint;
import org.company.nianglin.entity.ElderProfile;
import org.company.nianglin.entity.OrderFulfillmentEvent;
import org.company.nianglin.entity.OrderRejectLog;
import org.company.nianglin.entity.OrderStatusLog;
import org.company.nianglin.entity.OrderReview;
import org.company.nianglin.entity.SysUser;
import org.company.nianglin.exception.BusinessException;
import org.company.nianglin.mapper.AdminOperLogMapper;
import org.company.nianglin.mapper.AdminReadMapper;
import org.company.nianglin.mapper.CompanionAuditRecordMapper;
import org.company.nianglin.mapper.CompanionOrderMapper;
import org.company.nianglin.mapper.CompanionProfileMapper;
import org.company.nianglin.mapper.ComplaintMapper;
import org.company.nianglin.mapper.OrderFulfillmentEventMapper;
import org.company.nianglin.mapper.OrderReadMapper;
import org.company.nianglin.mapper.OrderRejectLogMapper;
import org.company.nianglin.mapper.OrderReviewMapper;
import org.company.nianglin.mapper.OrderStatusLogMapper;
import org.company.nianglin.mapper.SysUserMapper;
import org.company.nianglin.security.LoginUser;
import org.company.nianglin.security.SecurityProperties;
import org.company.nianglin.security.SecurityUtils;
import org.company.nianglin.security.TokenStore;
import org.company.nianglin.service.AdminService;
import org.company.nianglin.service.MessageService;
import org.company.nianglin.service.OrderService;
import org.company.nianglin.service.support.GovernanceTimeoutPolicy;
import org.company.nianglin.service.support.OperLogRecorder;
import org.company.nianglin.service.support.OrderTransitionService;
import org.company.nianglin.service.support.ReviewTagCodec;
import org.company.nianglin.service.support.UserNameResolver;
import org.company.nianglin.service.support.order.OrderView;
import org.company.nianglin.util.AesUtil;
import org.company.nianglin.util.ComplianceCheckUtil;
import org.company.nianglin.util.MaskUtil;
import org.company.nianglin.util.TimeUtil;
import org.company.nianglin.vo.AdminFulfillmentRiskItemVO;
import org.company.nianglin.vo.AdminOrderVO;
import org.company.nianglin.vo.AdminReviewVO;
import org.company.nianglin.vo.AdminUserVO;
import org.company.nianglin.vo.ArbitrateResultVO;
import org.company.nianglin.vo.AuditApplicationVO;
import org.company.nianglin.vo.AuditDecisionResultVO;
import org.company.nianglin.vo.AuditPageVO;
import org.company.nianglin.vo.ComplaintHandleResultVO;
import org.company.nianglin.vo.ComplaintVO;
import org.company.nianglin.vo.FulfillmentSummaryVO;
import org.company.nianglin.vo.ReassignResultVO;
import org.company.nianglin.vo.OperLogVO;
import org.company.nianglin.vo.OrderVO;
import org.company.nianglin.vo.ResetPasswordResultVO;
import org.company.nianglin.vo.UserStatusResultVO;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Period;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 管理后台服务实现。
 *
 * @author 银龄伴诊团队
 * @since M9
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AdminServiceImpl implements AdminService {

    /**
     * 管理员重置密码后的默认口令，见 {@code SecurityProperties#getDefaultPassword()}。
     *
     * <p>配置放在 {@code SecurityProperties} 而不是这里用 {@code @Value}，
     * 与本类既有的 {@code idCardKey} 注入方式保持一致，也让纯 Mockito 单测
     * 能直接构造本类（{@code @Value} 字段在不起容器时拿不到值）。</p>
     */

    /** 驳回原因的最小长度（文档 §3：5–200 字符） */
    private static final int MIN_REJECT_REASON_LENGTH = 5;

    /**
     * 风险列表的唯一排序（V3.1 · T6，spec §2.6）：
     * 风险等级降序 → 等待时长降序 → id 降序。
     *
     * <p>三个要点：</p>
     * <ul>
     *   <li><b>等待时长降序 = {@code create_time ASC}</b>：等得越久，下单时间越早。
     *       等待时长本身不落库，SQL 里也不存在这个列，按它排序等价于按下单时间反向排；</li>
     *   <li>{@code FIELD} 的参数顺序本身就是「严重度从高到低」，所以后面不写 DESC；</li>
     *   <li>不在四档内的脏值 {@code FIELD} 返回 0，会排在<b>最前</b> —— 异常数据优先暴露，
     *       而不是被沉到管理员翻不到的地方。</li>
     * </ul>
     *
     * <p>为什么整段 ORDER BY 走 {@code last()}：MyBatis-Plus 的 {@code orderBy*}
     * 只接受列，塞不进 {@code FIELD(...)} 这样的表达式；而混合「既 orderBy 又 last」
     * 会产出两个 ORDER BY 的非法 SQL，所以排序必须<b>整段</b>放进来，不能再调 {@code orderBy*}。</p>
     */
    private static final String FULFILLMENT_RISK_LIST_ORDER_BY =
            "ORDER BY FIELD(fulfillment_risk,'MANUAL_REQUIRED','URGENT','WARNING','NORMAL'), "
                    + "create_time ASC, id DESC";

    private final CompanionAuditRecordMapper auditRecordMapper;
    private final CompanionProfileMapper companionProfileMapper;
    private final SysUserMapper sysUserMapper;
    private final ComplaintMapper complaintMapper;
    private final CompanionOrderMapper orderMapper;
    private final AdminOperLogMapper operLogMapper;
    private final OperLogRecorder operLogRecorder;
    private final AdminReadMapper adminReadMapper;
    private final OrderReadMapper orderReadMapper;
    /** 拒单记录：改派前置校验「目标陪诊员是否拒过该单」用 */
    private final OrderRejectLogMapper orderRejectLogMapper;
    /** 评价巡查列表用（E4） */
    private final OrderReviewMapper orderReviewMapper;
    /** 履约事件流水：改派要留一条 ORDER_REASSIGNED 事件 */
    private final OrderFulfillmentEventMapper fulfillmentEventMapper;
    private final MessageService messageService;
    private final OrderService orderService;
    private final UserNameResolver userNameResolver;
    private final PasswordEncoder passwordEncoder;
    private final SecurityProperties securityProperties;
    private final TokenStore tokenStore;
    private final ObjectMapper objectMapper;
    /**
     * 订单状态流转日志（closure-2026-11 · P0-4）——封禁陪诊员把在手订单放回大厅时，
     * 要写一条 {@code operator_role = SYSTEM} 的状态日志，说明「不是某个人改的」。
     *
     * <p>放在构造参数<b>末尾</b>是为了不改动既有位置参数调用的顺序。</p>
     */
    private final OrderStatusLogMapper orderStatusLogMapper;

    /**
     * 订单读取口径（老人档案 / 姓名 / 年龄）——装配列表时只问它。
     *
     * <p>放在构造参数<b>末尾</b>：本类有 10 处测试用位置参数构造它，
     * 中间插一个会让所有调用点静默错位。</p>
     */
    private final OrderView orderView;

    /**
     * 状态流转唯一入口（ADR-0010）——封禁陪诊员把在手订单放回大厅时经由它。
     *
     * <p>放在构造参数<b>末尾</b>：同上（位置参数调用点会静默错位）。</p>
     */
    private final OrderTransitionService orderTransitionService;

    /**
     * 投诉「处理中超时」阈值（天，closure-2026-11 · P1-6）。
     *
     * <p>用 {@link Integer} 而不是 {@code int}：纯 Mockito 单测不起容器，字段保持 {@code null}，
     * 而 {@code null} 必须被当成默认阈值 3 —— 否则同一套判定会随「有没有 Spring 容器」而变。</p>
     */
    @Value("${nianglin.complaint.processing-timeout-days:3}")
    private Integer complaintTimeoutDays;

    /** 投诉超时阈值的实际取值（未注入时回落默认值） */
    private int complaintTimeoutDays() {
        return complaintTimeoutDays == null
                ? GovernanceTimeoutPolicy.DEFAULT_COMPLAINT_TIMEOUT_DAYS
                : complaintTimeoutDays;
    }

    /* ================================================================== */
    /* 1 / 2 / 3. 资质审核                                                 */
    /* ================================================================== */

    @Override
    public AuditPageVO auditList(AdminAuditQuery query) {
        LambdaQueryWrapper<CompanionAuditRecord> wrapper = Wrappers.lambdaQuery();
        applyAuditStatus(wrapper, query.getAuditStatus());
        applyKywordOnApplicant(wrapper, query.getKeyword());
        applySubmitTimeRange(wrapper, query.getStartDate(), query.getEndDate());
        wrapper.orderByAsc(CompanionAuditRecord::getAuditStatus)
                .orderByAsc(CompanionAuditRecord::getSubmitTime)
                .orderByAsc(CompanionAuditRecord::getId);

        Page<CompanionAuditRecord> page = auditRecordMapper.selectPage(query.toMpPage(), wrapper);

        Map<Long, SysUser> users = loadUsers(page.getRecords().stream()
                .map(CompanionAuditRecord::getApplicantUserId).toList());
        Map<Long, String> auditorNames = userNameResolver.resolveAll(page.getRecords().stream()
                .map(CompanionAuditRecord::getAuditAdminId)
                .filter(Objects::nonNull)
                .collect(LinkedHashSet::new, LinkedHashSet::add, LinkedHashSet::addAll));

        List<AuditApplicationVO> records = new ArrayList<>(page.getRecords().size());
        for (CompanionAuditRecord record : page.getRecords()) {
            SysUser applicant = users.get(record.getApplicantUserId());
            records.add(AuditApplicationVO.of(record,
                    applicant == null ? null : applicant.getUsername(),
                    MaskUtil.phone(applicant == null ? null : applicant.getPhone()),
                    maskedIdCard(record.getIdCard()),
                    parseCertificates(record.getCertificates()),
                    MaskUtil.name(auditorNames.get(record.getAuditAdminId())),
                    false));
        }

        return AuditPageVO.of(page.getTotal(), page.getCurrent(), page.getSize(), page.getPages(),
                auditStatusCounts(), records);
    }

    @Override
    public AuditApplicationVO auditDetail(Long id) {
        CompanionAuditRecord record = auditRecordMapper.selectById(id);
        if (record == null) {
            throw new BusinessException(ResultCode.COMPANION_NOT_FOUND, "资质申请不存在");
        }
        SysUser applicant = sysUserMapper.selectById(record.getApplicantUserId());
        String auditorName = record.getAuditAdminId() == null
                ? null
                : userNameResolver.resolve(record.getAuditAdminId());
        return AuditApplicationVO.of(record,
                applicant == null ? null : applicant.getUsername(),
                MaskUtil.phone(applicant == null ? null : applicant.getPhone()),
                maskedIdCard(record.getIdCard()),
                parseCertificates(record.getCertificates()),
                MaskUtil.name(auditorName),
                true);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public AuditDecisionResultVO decideAudit(Long id, AuditDecisionDTO dto) {
        CompanionAuditRecord record = auditRecordMapper.selectById(id);
        if (record == null) {
            throw new BusinessException(ResultCode.COMPANION_NOT_FOUND, "资质申请不存在");
        }
        AuditStatus current = AuditStatus.of(record.getAuditStatus());
        if (current == null || current != AuditStatus.PENDING) {
            // 已通过 / 已驳回都是终态。允许再审等于允许「先驳回再偷偷改成通过」，
            // 而两次审核的时间戳与审核人都会被覆盖掉，审计链就断了
            throw new BusinessException(ResultCode.AUDIT_STATUS_ILLEGAL);
        }

        boolean approved = Boolean.TRUE.equals(dto.getApproved());
        String rejectReason = trimmed(dto.getRejectReason());
        if (!approved && (rejectReason == null || rejectReason.length() < MIN_REJECT_REASON_LENGTH)) {
            throw new BusinessException(ResultCode.AUDIT_REASON_REQUIRED);
        }

        LoginUser me = SecurityUtils.currentUser();
        LocalDateTime now = LocalDateTime.now();

        auditRecordMapper.update(null, Wrappers.<CompanionAuditRecord>lambdaUpdate()
                .eq(CompanionAuditRecord::getId, id)
                .eq(CompanionAuditRecord::getAuditStatus, AuditStatus.PENDING.name())
                .set(CompanionAuditRecord::getAuditStatus,
                        approved ? AuditStatus.APPROVED.name() : AuditStatus.REJECTED.name())
                .set(CompanionAuditRecord::getRejectReason, approved ? null : rejectReason)
                .set(CompanionAuditRecord::getAuditAdminId, me.userId())
                .set(CompanionAuditRecord::getAuditRemark, trimmed(dto.getRemark()))
                .set(CompanionAuditRecord::getAuditTime, now));

        // 快照同步：订单模块只看 companion_profile.audit_status，
        // 只改流水不改快照会让「审核已通过」与「仍然接不了单」同时成立
        companionProfileMapper.update(null, Wrappers.<CompanionProfile>lambdaUpdate()
                .eq(CompanionProfile::getUserId, record.getApplicantUserId())
                .set(CompanionProfile::getAuditStatus,
                        approved ? AuditStatus.APPROVED.name() : AuditStatus.REJECTED.name())
                .set(CompanionProfile::getRejectReason, approved ? null : rejectReason)
                .set(CompanionProfile::getAuditAdminId, me.userId())
                .set(CompanionProfile::getAuditTime, now)
                .set(approved, CompanionProfile::getWorkStatus, WorkStatus.AVAILABLE.name()));

        if (approved) {
            upgradeToCompanion(record.getApplicantUserId());
        }

        Map<String, Object> params = new HashMap<>();
        params.put("result", approved ? "已通过" : "已驳回");
        params.put("rejectReason", approved ? "" : "原因：" + rejectReason);
        messageService.send(record.getApplicantUserId(), MessageType.AUDIT_RESULT, record.getId(), params);

        operLogRecorder.record(OperType.AUDIT_COMPANION, OperTargetType.COMPANION, record.getApplicantUserId(),
                "资质申请 #" + record.getId(), current.name(),
                approved ? AuditStatus.APPROVED.name() : AuditStatus.REJECTED.name(),
                approved ? "审核通过" : "审核驳回：" + rejectReason);

        log.info("资质审核完成 | applicationId={} | userId={} | approved={} | adminId={}",
                id, record.getApplicantUserId(), approved, me.userId());
        return AuditDecisionResultVO.of(id,
                approved ? AuditStatus.APPROVED : AuditStatus.REJECTED);
    }

    /** 审核通过后把账号角色提升为陪诊员；已经是陪诊员则不动 */
    private void upgradeToCompanion(Long userId) {
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null || RoleConstants.COMPANION.equals(user.getRole())) {
            return;
        }
        sysUserMapper.update(null, Wrappers.<SysUser>lambdaUpdate()
                .eq(SysUser::getId, userId)
                .set(SysUser::getRole, RoleConstants.COMPANION));
        // 角色写在 token 里，不递增密码版本的话，申请人手里那张「FAMILY」的旧令牌
        // 会一直用到过期为止 —— 那时用户会看到「资质已通过」却怎么都进不了陪诊员页面，
        // 而所有排查都会指向「后端鉴权坏了」。递增版本让他重新登录一次，拿到新角色
        tokenStore.bumpPasswordVersion(userId);
        log.info("账号角色已升级为陪诊员（旧令牌已失效，需重新登录） | userId={}", userId);
    }

    /* ================================================================== */
    /* 4 ~ 7. 用户管理                                                     */
    /* ================================================================== */

    @Override
    public PageResult<AdminUserVO> userList(AdminUserQuery query) {
        Page<SysUser> page = sysUserMapper.selectPage(query.toMpPage(), userWrapper(query));
        List<SysUser> rows = page.getRecords();
        if (rows.isEmpty()) {
            return new PageResult<>(page.getTotal(), page.getCurrent(), page.getSize(), page.getPages(), List.of());
        }

        Map<Long, Integer> orderCounts = orderCountsOf(rows.stream().map(SysUser::getId).toList());
        List<AdminUserVO> records = new ArrayList<>(rows.size());
        for (SysUser user : rows) {
            records.add(AdminUserVO.of(user, orderCounts.get(user.getId())));
        }
        return PageResult.of(page, records);
    }

    @Override
    public List<SysUser> queryUsersForExport(AdminUserQuery query, int limit) {
        return sysUserMapper.selectList(userWrapper(query)
                // 多查一行：够用来判断「是否超限」，又不必先 COUNT 一次
                .last("LIMIT " + (limit + 1)));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public UserStatusResultVO disableUser(Long id, UserDisableDTO dto) {
        SysUser user = requireUser(id);
        if (RoleConstants.ADMIN.equals(user.getRole())) {
            // 管理员互封是权限事故的常见起点：一旦有两个管理员互相封禁，
            // 系统就再也没有人能解封。真要停用管理员账号，应该直接改库并走线下审批
            throw new BusinessException(ResultCode.CANNOT_DISABLE_ADMIN);
        }
        if (AccountStatus.DISABLED.equals(user.getStatus())) {
            throw new BusinessException(ResultCode.USER_DISABLED);
        }

        String reason = dto.getReason().trim();

        // P0-4：封禁陪诊员前必须先处置他名下的在手订单。
        //
        // 不处置就封 = 造出一批无主订单：被封的陪诊员打不了卡、完不成订单，
        // 家属取消不了（取消只允许待接单），履约风险中心也看不到（只扫待接单），
        // 而后台没有任何告警 —— 只能靠人发现订单永远停在「服务中」。
        List<CompanionOrder> activeOrders = activeOrdersOf(id);
        ActiveOrderAction action = dto.getActiveOrderAction();
        if (!activeOrders.isEmpty() && action == null) {
            // 没给处置方式 → 拒绝封禁，并把张数带给前端弹处置选择框
            throw new BusinessException(ResultCode.COMPANION_HAS_ACTIVE_ORDER,
                    "该陪诊员名下有 " + activeOrders.size() + " 张在途订单，请先处置后再封禁",
                    Map.of("activeOrderCount", activeOrders.size()));
        }
        for (CompanionOrder order : activeOrders) {
            if (action == ActiveOrderAction.RELEASE) {
                releaseOrderToHall(order);
            } else {
                cancelActiveOrder(order);
            }
        }

        sysUserMapper.update(null, Wrappers.<SysUser>lambdaUpdate()
                .eq(SysUser::getId, id)
                .eq(SysUser::getStatus, AccountStatus.NORMAL)
                .set(SysUser::getStatus, AccountStatus.DISABLED)
                .set(SysUser::getRemark, reason));

        // 双重失效：Redis 标记让 JwtAuthenticationFilter 就地返回 403（验收要求「立即」），
        // 密码版本 +1 让所有已签发令牌在过滤器第一关就失效（兜住标记被误删的情况）
        tokenStore.markBanned(id);
        tokenStore.bumpPasswordVersion(id);

        Map<String, Object> params = new HashMap<>();
        params.put("content", "您的账号已被封禁，原因：" + reason + "。如有疑问请联系平台管理员。");
        messageService.send(id, MessageType.SYSTEM_NOTICE, null, params);

        operLogRecorder.record(OperType.DISABLE_USER, OperTargetType.USER, id, user.getUsername(),
                AccountStatus.NORMAL, AccountStatus.DISABLED, operRemark(reason, action, activeOrders));

        log.info("用户已封禁 | userId={} | adminId={} | 处置在途订单={}",
                id, SecurityUtils.currentUserId(), activeOrders.size());
        return UserStatusResultVO.of(id, AccountStatus.DISABLED);
    }

    /**
     * 封禁陪诊员时他名下的在手订单（「已接单」/「服务中」）。
     *
     * <p>只取这两种状态：待接单的订单还没有主人，不构成「无主订单」；
     * 已完成 / 已取消 / 已评价都是终态，不该被一次封禁翻出来。</p>
     */
    private List<CompanionOrder> activeOrdersOf(Long companionUserId) {
        List<CompanionOrder> orders = orderMapper.selectList(Wrappers.<CompanionOrder>lambdaQuery()
                .eq(CompanionOrder::getCompanionId, companionUserId)
                .in(CompanionOrder::getStatus,
                        OrderStatus.ACCEPTED.name(), OrderStatus.IN_SERVICE.name()));
        return orders == null ? List.of() : orders;
    }

    /**
     * 处置方式 RELEASE：把在手订单放回大厅（由别人接手）。
     *
     * <p>状态写入走 {@link OrderTransitionService#releaseToHall} 这唯一入口 ——
     * 本类<b>不再自己拼状态 UPDATE</b>。原先这里有一条 {@code lambdaUpdate} 直接把
     * {@code status} 改成 {@code PENDING}，于是 ADR-0010 的「唯一入口」在代码里实际有三条，
     * 而这条旁路既不跑 {@code collapseRiskOnLeavingPending}，也要手写状态日志。</p>
     */
    private void releaseOrderToHall(CompanionOrder order) {
        boolean released = orderTransitionService.releaseToHall(order, "陪诊员账号被封禁，订单退回待接单");
        if (!released) {
            // 并发下这张单已经不在他名下了 —— 不影响结果，也不该在这里抛错
            log.warn("放回大厅失败：订单已不在该陪诊员名下 | orderId={} | companionId={}",
                    order.getId(), order.getCompanionId());
            return;
        }
        writeReleaseEvent(order);
        notifyOrderReleased(order);
    }

    /**
     * 处置方式 CANCEL：强制取消在手订单。
     *
     * <p>走 {@link OrderService#forceTerminal} 这唯一的状态写入入口，
     * 不在这里另写一份状态 UPDATE —— 强制终态的固有约束（P0-5 已结算不可取消、
     * P0-7 无陪诊员不可强制完成）都在那一层。</p>
     */
    private void cancelActiveOrder(CompanionOrder order) {
        String cancelReason = "接单陪诊员账号异常，平台强制取消";
        orderService.forceTerminal(order.getId(), OrderStatus.CANCELLED, cancelReason);

        Map<String, Object> params = new HashMap<>(2);
        params.put("orderNo", order.getOrderNo());
        params.put("reason", cancelReason);
        messageService.send(order.getFamilyId(), MessageType.ORDER_CANCELLED, order.getId(), params);
    }

    /** 放回大厅的履约事件：让风险中心与订单详情能看出「因封禁导致的改派」 */
    private void writeReleaseEvent(CompanionOrder order) {
        FulfillmentRisk risk = FulfillmentRisk.of(order.getFulfillmentRisk());
        if (risk == null) {
            risk = FulfillmentRisk.NORMAL;
        }
        OrderFulfillmentEvent event = new OrderFulfillmentEvent();
        event.setOrderId(order.getId());
        event.setEventType(FulfillmentEventType.ORDER_REASSIGNED.name());
        event.setFromRisk(risk.name());
        event.setToRisk(risk.name());
        event.setTriggerSource(TriggerSource.ADMIN.name());
        event.setOperatorId(SecurityUtils.currentUserId());
        event.setOperatorRole(RoleConstants.ADMIN);
        event.setRemark("陪诊员账号被封禁，订单退回待接单");
        event.setOperateTime(LocalDateTime.now());
        fulfillmentEventMapper.insert(event);
    }

    /** 通知家属：订单已退回待接单，平台正在重新安排陪诊员 */
    private void notifyOrderReleased(CompanionOrder order) {
        Map<String, Object> params = new HashMap<>(1);
        params.put("content", "您的订单 " + order.getOrderNo()
                + " 因接单陪诊员账号异常已退回待接单，平台正在重新安排陪诊员。");
        messageService.send(order.getFamilyId(), MessageType.SYSTEM_NOTICE, order.getId(), params);
    }

    /**
     * 封禁审计备注：把「仅封禁」与「封禁并处置 N 张单」区分开，
     * 并留下处置方式与单号摘要，事后能还原当时怎么处理的。
     */
    private static String operRemark(String reason, ActiveOrderAction action, List<CompanionOrder> orders) {
        if (orders == null || orders.isEmpty()) {
            return reason;
        }
        StringBuilder nos = new StringBuilder();
        for (CompanionOrder order : orders) {
            if (nos.length() > 0) {
                nos.append('、');
            }
            nos.append(order.getOrderNo());
        }
        return reason + "（封禁并处置在途订单 " + orders.size() + " 张："
                + (action == null ? "未指定" : action.getLabel()) + "；单号 " + nos + "）";
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public UserStatusResultVO enableUser(Long id, UserEnableDTO dto) {
        SysUser user = requireUser(id);
        if (!AccountStatus.DISABLED.equals(user.getStatus())) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "该用户当前未被封禁");
        }

        sysUserMapper.update(null, Wrappers.<SysUser>lambdaUpdate()
                .eq(SysUser::getId, id)
                .eq(SysUser::getStatus, AccountStatus.DISABLED)
                .set(SysUser::getStatus, AccountStatus.NORMAL)
                .set(SysUser::getRemark, trimmed(dto.getRemark())));

        tokenStore.unmarkBanned(id);
        // 密码版本再 +1：封禁期间旧令牌已在过滤器失效，但版本号不递增的话，
        // 「封禁时递增过的版本」仍然匹配，旧令牌会随标记擦除而复活
        tokenStore.bumpPasswordVersion(id);

        Map<String, Object> params = new HashMap<>();
        params.put("content", "您的账号已恢复正常，可以继续使用。");
        messageService.send(id, MessageType.SYSTEM_NOTICE, null, params);

        operLogRecorder.record(OperType.ENABLE_USER, OperTargetType.USER, id, user.getUsername(),
                AccountStatus.DISABLED, AccountStatus.NORMAL, trimmed(dto.getRemark()));

        log.info("用户已解封 | userId={} | adminId={}", id, SecurityUtils.currentUserId());
        return UserStatusResultVO.of(id, AccountStatus.NORMAL);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ResetPasswordResultVO resetPassword(Long id, ResetPasswordDTO dto) {
        SysUser user = requireUser(id);

        // 管理员显式指定了新口令就用它，否则回退部署配置的默认口令。
        // ⚠️ 这个局部变量只用于 encode()，任何一行把它拼进字符串的日志都会把明文口令
        //    写进磁盘。下面的 log.info 一律不带它，响应体也不带它。
        String rawPassword = (dto.getNewPassword() != null && !dto.getNewPassword().isBlank())
                ? dto.getNewPassword()
                : securityProperties.getDefaultPassword();

        sysUserMapper.update(null, Wrappers.<SysUser>lambdaUpdate()
                .eq(SysUser::getId, id)
                .set(SysUser::getPassword, passwordEncoder.encode(rawPassword))
                .set(SysUser::getNeedChangePassword, 1));

        // 重置密码等于「凭据已换人掌握」，旧令牌必须立即失效，
        // 否则拿到旧令牌的人在新密码生效后仍能继续操作
        tokenStore.bumpPasswordVersion(id);

        Map<String, Object> params = new HashMap<>();
        // ⚠️ 站内信正文**不含任何口令**（无论管理员自设还是默认口令）：
        //    站内信是落库数据，含口令等于把口令长期写进数据库。
        //    正确做法是管理员线下/电话转交用户 —— 前端会把管理员刚输入的新口令
        //    回显一次供其抄写。平台**绝不能**声称自己已经把口令送达了。
        //
        // ⚠️ 两条文案必须分开：走部署默认口令时，用户手里**没有任何**口令来源，
        //    说「请使用管理员告知的新密码」等于把用户引到一个不存在的东西上 ——
        //    那正是本轮要修的「假成功」。这种情况只能让用户联系管理员。
        boolean adminProvided = dto.getNewPassword() != null && !dto.getNewPassword().isBlank();
        params.put("content", adminProvided
                ? "您的登录密码已被管理员重置，请使用管理员告知的新密码登录并立即修改。"
                : "您的登录密码已被管理员重置为初始密码，请联系管理员获取具体口令，登录后立即修改。");
        messageService.send(id, MessageType.SYSTEM_NOTICE, null, params);

        operLogRecorder.record(OperType.RESET_PASSWORD, OperTargetType.USER, id, user.getUsername(),
                null, null, dto.getRemark().trim());

        log.info("用户密码已重置 | userId={} | adminId={} | 使用管理员自设口令={}",
                id, SecurityUtils.currentUserId(), adminProvided);
        // ⚠️ 响应**不含任何口令**：这是仓库的安全验收判据
        // （docs/security/安全评估报告-2026-10-18.md §8.2 P0-3「接口响应不含口令字段」）。
        // 管理员要转交口令给用户，由前端用他刚输入的值展示，服务端不回传、不记录。
        return ResetPasswordResultVO.of(id);
    }

    /* ================================================================== */
    /* 8 / 9. 订单管理                                                     */
    /* ================================================================== */

    @Override
    public PageResult<AdminOrderVO> orderList(AdminOrderQuery query) {
        Page<CompanionOrder> page = orderMapper.selectPage(query.toMpPage(), orderWrapper(query));
        return PageResult.of(page, toAdminOrderVos(page.getRecords()));
    }

    @Override
    public List<CompanionOrder> queryOrdersForExport(AdminOrderQuery query, int limit) {
        return orderMapper.selectList(orderWrapper(query)
                .last("LIMIT " + (limit + 1)));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ArbitrateResultVO arbitrate(Long id, ArbitrateDTO dto) {
        OrderStatus target = OrderStatus.of(dto.getTargetStatus());
        if (target == null || !target.isAdminForceable()) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "目标状态只能是 COMPLETED 或 CANCELLED");
        }

        // 先读一次拿 beforeStatus 用于日志；forceTerminal 内部还有一次读取与条件更新，
        // 真正的并发保护在 SQL 的 .eq(status, 读到的状态) 上，不依赖这一次读
        CompanionOrder before = orderMapper.selectById(id);
        if (before == null) {
            throw new BusinessException(ResultCode.ORDER_NOT_FOUND);
        }

        // ⚠️ 变更前的状态与单号必须**在此刻**快照成局部变量，不能等到写日志时再读 before。
        //    arbitrate 与 forceTerminal 在同一个 @Transactional 里，forceTerminal 会用同一个
        //    SqlSession 再查一次同一 id —— MyBatis 一级缓存（localCacheScope=SESSION，默认开）
        //    对「相同语句 + 相同参数」返回的是**同一个对象实例**，forceTerminal 随后把这个实例的
        //    status 改成了目标状态。于是 arbitrate 里再读 before.getStatus() 拿到的已经是新值，
        //    admin_oper_log.before_status 会被记成「变更后」的状态：
        //    管理员把 IN_SERVICE 强制改成 CANCELLED，日志里却成了 CANCELLED → CANCELLED，
        //    纠纷取证最关键的那一环（管理员覆盖了哪个状态）就此丢失。
        //    种子数据里那两条 ARBITRATE_ORDER 记录是正确的，因为它们是 SQL 直接 INSERT 的，
        //    没走这条代码路径 —— 所以这个缺陷在种子数据里完全看不出来。
        OrderStatus beforeStatus = OrderStatus.of(before.getStatus());
        String beforeOrderNo = before.getOrderNo();

        String result = dto.getResult().trim();
        boolean refundToFamily = Boolean.TRUE.equals(dto.getRefundToFamily());
        boolean penaltyToCompanion = Boolean.TRUE.equals(dto.getPenaltyToCompanion());
        StringBuilder remark = new StringBuilder("管理员纠纷处理：").append(result);
        if (refundToFamily) {
            // 一期不做在线支付，这里只是一条记账线索：真要退款走线下，
            // 平台只把「该退」这件事留在状态日志与操作日志里
            remark.append("；标记退费给家属（线下结算）");
        }
        if (penaltyToCompanion) {
            remark.append("；对陪诊员计违规");
        }

        CompanionOrder after = orderService.forceTerminal(id, target, remark.toString());

        // P1-3：把两个执法开关落成**结构化字段**。
        //
        // 旧实现只往 remark 里追加一句话（「标记退费给家属」「对陪诊员计违规」），
        // 那是自由文本：事后查不到、统计不了，「累计违规 N 次应限制接单」这类治理动作
        // 因此没有数据基础 —— 管理员以为自己记下了，系统其实什么都没记。
        //
        // 现在两列都是订单行上的事实：
        //   arbitrate_flag = 1 → 本次仲裁判定**对服务方不利**（对陪诊员计违规）
        //   refund_flag    = 1 → 本次仲裁判定**需退费给家属**（线下执行，一期不做在线支付）
        //
        // 与 forceTerminal 同一事务：强制终态失败（已终态 / 已结算 / 无陪诊员）时，
        // 这两个标记同样不会留下 —— 否则会出现「订单没仲裁成，却记了陪诊员一笔违规」。
        int flagRows = orderMapper.update(null, Wrappers.<CompanionOrder>lambdaUpdate()
                .eq(CompanionOrder::getId, id)
                .set(CompanionOrder::getArbitrateFlag, penaltyToCompanion ? 1 : 0)
                .set(CompanionOrder::getRefundFlag, refundToFamily ? 1 : 0));
        if (flagRows == 0) {
            // 写不进去就整体回滚：仲裁标记丢失比仲裁失败更难解释
            log.warn("仲裁标记写入影响行数为 0 | orderId={} | adminId={}", id, SecurityUtils.currentUserId());
            throw new BusinessException(ResultCode.SYSTEM_ERROR, "订单状态已变更，仲裁标记未写入，请刷新后重试");
        }
        // 内存对象同步：同一事务内后续再读这张单，看到的必须是刚写下的判定
        before.setArbitrateFlag(penaltyToCompanion ? 1 : 0);
        before.setRefundFlag(refundToFamily ? 1 : 0);
        LocalDateTime handleTime = LocalDateTime.now();

        // 双方各发一条：只通知家属会让陪诊员在事后才知道自己被判定有责任，
        // 而只通知陪诊员会让家属继续等一个不会到来的服务
        Map<String, Object> params = new HashMap<>();
        params.put("orderNo", before.getOrderNo());
        params.put("reason", result);
        MessageType messageType = target == OrderStatus.CANCELLED
                ? MessageType.ORDER_CANCELLED
                : MessageType.ORDER_COMPLETED;
        messageService.send(before.getFamilyId(), messageType, id, params);
        messageService.send(before.getCompanionId(), messageType, id, params);

        operLogRecorder.record(OperType.ARBITRATE_ORDER, OperTargetType.ORDER, id, beforeOrderNo,
                beforeStatus.name(), after.getStatus(), remark.toString());

        log.info("纠纷处理完成 | orderId={} | {} → {} | adminId={}",
                id, beforeStatus, after.getStatus(), SecurityUtils.currentUserId());
        return ArbitrateResultVO.of(id, target, handleTime);
    }

    /* ================================================================== */
    /* 评价巡查（E4）                                                     */
    /* ================================================================== */

    /**
     * 评价巡查列表（E4）。
     *
     * <p><b>与 {@code GET /api/review/companion/{id}} 的关键区别</b>：
     * 那条链路是「公开口碑」，硬编码只返回<b>有效</b>评价
     * （{@code ReviewServiceImpl#byCompanion} 里写死了 {@code eq(is_valid, 1)}），
     * 管理员用它<b>永远看不到已被裁定无效的评价</b> ——
     * 而「裁完就从列表里消失」的评价等于从来没被巡查过。
     * 所以本方法不写死有效性条件，而是把它做成一个可筛的三态参数。</p>
     *
     * <p>姓名一律脱敏，与 {@code ReviewVO} 同口径 ——
     * 订单详情那条「全名豁免」只对详情页成立，不适用于列表。</p>
     */
    @Override
    public PageResult<AdminReviewVO> reviewList(AdminReviewQuery query) {
        LambdaQueryWrapper<OrderReview> wrapper = Wrappers.lambdaQuery();
        if (query.getCompanionId() != null) {
            wrapper.eq(OrderReview::getCompanionId, query.getCompanionId());
        }
        if (query.getMinScore() != null) {
            wrapper.ge(OrderReview::getScore, query.getMinScore());
        }
        if (query.getMaxScore() != null) {
            wrapper.le(OrderReview::getScore, query.getMaxScore());
        }
        // isValid 三态：null = 不限 / true = 只看有效 / false = 只看已被裁定无效。
        // ⚠️ 这里查的是**原值**（0/1），不是 ReviewVO 里的布尔语义 ——
        //    is_valid 为 null 的 V1 老数据视为有效（与 ReviewVO.of 的兜底一致），
        //    因此「只看有效」必须写成 (is_valid = 1 OR is_valid IS NULL)。
        if (query.getIsValid() != null) {
            if (query.getIsValid()) {
                wrapper.and(w -> w.eq(OrderReview::getIsValid, 1).or().isNull(OrderReview::getIsValid));
            } else {
                wrapper.eq(OrderReview::getIsValid, 0);
            }
        }
        if (StringUtils.hasText(query.getKeyword())) {
            String keyword = query.getKeyword().trim();
            wrapper.and(w -> w.like(OrderReview::getContent, keyword)
                    .or().like(OrderReview::getOrderNo, keyword));
        }
        applyRange(wrapper, OrderReview::getCreateTime, query.getStartDate(), query.getEndDate(), "评价时间");

        // 最新的在前：巡查是「看最近发生了什么」，不是「看最老还没看的」
        wrapper.orderByDesc(OrderReview::getCreateTime).orderByDesc(OrderReview::getId);

        Page<OrderReview> page = orderReviewMapper.selectPage(query.toMpPage(), wrapper);
        List<OrderReview> rows = page.getRecords();
        if (rows.isEmpty()) {
            return new PageResult<>(page.getTotal(), page.getCurrent(), page.getSize(), page.getPages(), List.of());
        }

        Set<Long> userIds = new LinkedHashSet<>();
        for (OrderReview review : rows) {
            userIds.add(review.getFamilyId());
            if (review.getCompanionId() != null) {
                userIds.add(review.getCompanionId());
            }
        }
        Map<Long, String> names = userNameResolver.resolveAll(userIds);

        List<AdminReviewVO> records = new ArrayList<>(rows.size());
        for (OrderReview review : rows) {
            records.add(AdminReviewVO.of(review,
                    names.get(review.getFamilyId()),
                    names.get(review.getCompanionId()),
                    parseReviewTags(review.getTags())));
        }
        return PageResult.of(page, records);
    }

    /**
     * 评价标签 JSON 解析 —— 与 {@code ReviewServiceImpl} 共用 {@link ReviewTagCodec}。
     *
     * <p>以前这里是逐字复制的第二份实现，注释里写着「重复的代价小于耦合的代价」。
     * 但两处解析的差异只体现在「改了一处忘了另一处」时：同一条评价在两个页面上
     * 标签一个有一个没有，不报错也不告警 —— 这类漂移靠注释维持不了，
     * 所以收敛到 {@link ReviewTagCodec}。</p>
     */
    private List<String> parseReviewTags(String json) {
        return ReviewTagCodec.parse(json, objectMapper);
    }

    /* ================================================================== */
    /* 10 / 11. 投诉管理                                                   */
    /* ================================================================== */

    @Override
    public PageResult<ComplaintVO> complaintList(AdminComplaintQuery query) {
        LambdaQueryWrapper<Complaint> wrapper = Wrappers.lambdaQuery();
        if (StringUtils.hasText(query.getStatus())) {
            ComplaintStatus status = ComplaintStatus.of(query.getStatus());
            if (status == null) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "投诉状态取值不合法：" + query.getStatus());
            }
            wrapper.eq(Complaint::getStatus, status.name());
        }
        if (StringUtils.hasText(query.getType())) {
            if (org.company.nianglin.constant.ComplaintType.of(query.getType()) == null) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "投诉类型取值不合法：" + query.getType());
            }
            wrapper.eq(Complaint::getType, query.getType().trim().toUpperCase());
        }
        if (StringUtils.hasText(query.getKeyword())) {
            String keyword = query.getKeyword().trim();
            wrapper.and(w -> w.like(Complaint::getContent, keyword)
                    .or().like(Complaint::getOrderNo, keyword));
        }
        applyRange(wrapper, Complaint::getCreateTime, query.getStartDate(), query.getEndDate(), "提交时间");
        // 待处理的排在最前面：管理端列表的第一屏应该就是待办，而不是最新提交的
        wrapper.orderByAsc(Complaint::getStatus)
                .orderByDesc(Complaint::getCreateTime)
                .orderByDesc(Complaint::getId);

        Page<Complaint> page = complaintMapper.selectPage(query.toMpPage(), wrapper);
        List<Complaint> rows = page.getRecords();
        if (rows.isEmpty()) {
            return new PageResult<>(page.getTotal(), page.getCurrent(), page.getSize(), page.getPages(), List.of());
        }

        Set<Long> userIds = new LinkedHashSet<>();
        for (Complaint complaint : rows) {
            userIds.add(complaint.getComplainantId());
            userIds.add(complaint.getTargetUserId());
        }
        Map<Long, String> names = userNameResolver.resolveAll(userIds);

        List<ComplaintVO> records = new ArrayList<>(rows.size());
        LocalDateTime now = LocalDateTime.now();
        for (Complaint complaint : rows) {
            // 超时标记（P1-6）：只升级可见性，不改状态 ——
            // 管理员在列表里一眼看到「这条卡住了」，处置权仍然在人手里
            Integer overdueDays = GovernanceTimeoutPolicy.overdueDays(complaint.getStatus(),
                    complaint.getUpdateTime(), complaint.getCreateTime(), now, complaintTimeoutDays());
            records.add(ComplaintVO.of(complaint,
                    names.get(complaint.getComplainantId()),
                    names.get(complaint.getTargetUserId()),
                    parseEvidence(complaint.getEvidence()),
                    overdueDays));
        }
        return PageResult.of(page, records);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ComplaintHandleResultVO handleComplaint(Long id, ComplaintHandleDTO dto) {
        Complaint complaint = complaintMapper.selectById(id);
        if (complaint == null) {
            throw new BusinessException(ResultCode.COMPLAINT_NOT_FOUND);
        }
        ComplaintStatus target = ComplaintStatus.of(dto.getStatus());
        if (target == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "投诉状态取值不合法：" + dto.getStatus());
        }
        ComplaintStatus current = ComplaintStatus.of(complaint.getStatus());
        if (current == null) {
            throw new BusinessException(ResultCode.CONFLICT, "投诉状态数据异常，请联系开发处理");
        }
        if (current == target) {
            throw new BusinessException(ResultCode.CONFLICT, "投诉已处于该状态");
        }
        if (!current.canTransitTo(target)) {
            // 状态机只可正向流转；回退（例如把已结案的投诉改回处理中）一律 409
            throw new BusinessException(ResultCode.CONFLICT,
                    "投诉状态不能从「" + current.getLabel() + "」变更为「" + target.getLabel() + "」");
        }

        LoginUser me = SecurityUtils.currentUser();
        LocalDateTime now = LocalDateTime.now();
        boolean terminal = target.isTerminal();

        complaintMapper.update(null, Wrappers.<Complaint>lambdaUpdate()
                .eq(Complaint::getId, id)
                .eq(Complaint::getStatus, current.name())
                .set(Complaint::getStatus, target.name())
                .set(Complaint::getHandleResult, dto.getHandleResult().trim())
                .set(Complaint::getPenaltyToTarget, Boolean.TRUE.equals(dto.getPenaltyToTarget()) ? 1 : 0)
                .set(Complaint::getHandleAdminId, me.userId())
                .set(Complaint::getHandleTime, now));

        if (terminal) {
            // 只在终态通知双方：中间态（处理中）也发的话，用户会收到一条
            // 「已处理完成」的消息，而实际处理还在进行
            Map<String, Object> params = new HashMap<>();
            params.put("orderNo", complaint.getOrderNo());
            params.put("handleResult", dto.getHandleResult().trim());
            messageService.send(complaint.getComplainantId(), MessageType.COMPLAINT_HANDLED, id, params);
            messageService.send(complaint.getTargetUserId(), MessageType.COMPLAINT_HANDLED, id, params);
        }

        operLogRecorder.record(OperType.HANDLE_COMPLAINT, OperTargetType.COMPLAINT, id, complaint.getOrderNo(),
                current.name(), target.name(), dto.getHandleResult().trim());

        log.info("投诉已处理 | complaintId={} | {} → {} | adminId={}",
                id, current.name(), target.name(), me.userId());
        return ComplaintHandleResultVO.of(id, target, now);
    }

    /* ================================================================== */
    /* 12. 操作日志                                                        */
    /* ================================================================== */

    @Override
    public PageResult<OperLogVO> operLogList(OperLogQuery query) {
        LambdaQueryWrapper<AdminOperLog> wrapper = Wrappers.lambdaQuery();
        if (query.getOperatorId() != null) {
            wrapper.eq(AdminOperLog::getOperatorId, query.getOperatorId());
        }
        if (StringUtils.hasText(query.getOperType())) {
            OperType type = OperType.of(query.getOperType());
            if (type == null) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "操作类型取值不合法：" + query.getOperType());
            }
            wrapper.eq(AdminOperLog::getOperType, type.name());
        }
        if (StringUtils.hasText(query.getTargetType())) {
            OperTargetType type = OperTargetType.of(query.getTargetType());
            if (type == null) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "目标类型取值不合法：" + query.getTargetType());
            }
            wrapper.eq(AdminOperLog::getTargetType, type.name());
        }
        if (query.getTargetId() != null) {
            wrapper.eq(AdminOperLog::getTargetId, query.getTargetId());
        }
        // 时间区间用 ge / le 而不是 between：两个边界都要含端点，
        // 管理员输入 10:00:00–10:00:00 时应该能查到那一刻的操作
        if (query.getStartTime() != null) {
            wrapper.ge(AdminOperLog::getOperTime, query.getStartTime());
        }
        if (query.getEndTime() != null) {
            wrapper.le(AdminOperLog::getOperTime, query.getEndTime());
        }
        wrapper.orderByDesc(AdminOperLog::getOperTime).orderByDesc(AdminOperLog::getId);

        Page<AdminOperLog> page = operLogMapper.selectPage(query.toMpPage(), wrapper);
        return PageResult.of(page, page.getRecords().stream().map(OperLogVO::of).toList());
    }

    /* ================================================================== */
    /* 11 / 12. 履约风险中心（V3.1 · T6）                                  */
    /* ================================================================== */

    @Override
    public FulfillmentSummaryVO fulfillmentSummary() {
        // 分组计数整表跑一次（不带 risk 筛选）：四张卡必须显示整口径数字，
        // 管理员一按等级筛选，卡片跟着变就没有参考价值了
        List<Map<String, Object>> rows =
                adminReadMapper.selectFulfillmentRiskCounts(FULFILLMENT_SCOPE_STATUS);
        return FulfillmentSummaryVO.of(rows);
    }

    @Override
    public PageResult<AdminFulfillmentRiskItemVO> fulfillmentRiskList(FulfillmentRiskQuery query) {
        FulfillmentRisk risk = parseRiskFilter(query.getRisk());

        LambdaQueryWrapper<CompanionOrder> wrapper = Wrappers.<CompanionOrder>lambdaQuery()
                .eq(CompanionOrder::getStatus, FULFILLMENT_SCOPE_STATUS);
        if (risk != null) {
            wrapper.eq(CompanionOrder::getFulfillmentRisk, risk.name());
        }
        // 整段排序必须走 last()（见 FULFILLMENT_RISK_LIST_ORDER_BY 的说明），
        // 因此这里不能再调 orderBy*
        wrapper.last(FULFILLMENT_RISK_LIST_ORDER_BY);

        Page<CompanionOrder> page = orderMapper.selectPage(query.toMpPage(), wrapper);
        return PageResult.of(page, toFulfillmentRiskItems(page.getRecords()));
    }

    /**
     * 履约风险候选集的<b>唯一</b>状态条件（V3.1 · T6）：只统计待接单。
     *
     * <p>计数 SQL 与列表查询都从这里取值，两处口径由同一个方法绑定。
     * 拆成两处各写各的，最后会得到「卡片显示 5 单、列表只有 4 行」这种
     * 没人能解释的对不上账。</p>
     */
    private static final String FULFILLMENT_SCOPE_STATUS = OrderStatus.PENDING.name();

    /** 解析风险等级筛选；缺省返回 {@code null} 表示全部，非法值 {@code 400} 不静默忽略 */
    private FulfillmentRisk parseRiskFilter(String raw) {
        if (!StringUtils.hasText(raw)) {
            return null;
        }
        FulfillmentRisk risk = FulfillmentRisk.of(raw.trim());
        if (risk == null) {
            // 静默忽略非法等级会让管理员以为筛过的结果就是全部，
            // 而他此刻正需要知道「没有符合这个条件的」还是「条件没生效」
            throw new BusinessException(ResultCode.PARAM_ERROR,
                    "risk 只能是 NORMAL / WARNING / URGENT / MANUAL_REQUIRED 之一");
        }
        return risk;
    }

    /**
     * 批量装配风险列表项。
     *
     * <p>整页两条批量查询：老人姓名一份、人工介入标记一份。
     * 逐行查会把一页 10 条变成 20 次往返。</p>
     *
     * <p>姓名与订单号在此处脱敏 —— 列表口径一律脱敏（spec §2.6），
     * 订单详情的全名豁免只对详情生效。</p>
     */
    private List<AdminFulfillmentRiskItemVO> toFulfillmentRiskItems(List<CompanionOrder> orders) {
        if (orders.isEmpty()) {
            return List.of();
        }

        OrderView.Batch batch = orderView.load(orders);

        Set<Long> coordinated = new HashSet<>(adminReadMapper.selectAdminCoordinatedOrderIds(
                orders.stream().map(CompanionOrder::getId).toList()));

        LocalDateTime now = LocalDateTime.now();
        return orders.stream().map(order -> {
            FulfillmentRisk risk = FulfillmentRisk.of(order.getFulfillmentRisk());
            if (risk == null) {
                // 列是 NOT NULL DEFAULT 'NORMAL'，到这里只能是人工改库的脏值；
                // 按 NORMAL 展示与顶部计数的口径保持一致（脏值同样并入 normal）
                risk = FulfillmentRisk.NORMAL;
            }
            return new AdminFulfillmentRiskItemVO()
                    .setOrderId(order.getId())
                    .setOrderNo(OrderView.maskedOrderNo(order))
                    .setElderName(batch.elderName(order, OrderView.NameStyle.MASKED))
                    .setHospital(order.getHospital())
                    .setDepartment(order.getDepartment())
                    .setVisitTime(order.getVisitTime())
                    .setFulfillmentRisk(risk.name())
                    .setFulfillmentRiskLabel(risk.getLabel())
                    // 等待时长不落库、装配现算，钳制规则与订单详情共用 TimeUtil
                    .setWaitMinutes(TimeUtil.elapsedMinutes(order.getCreateTime(), now))
                    .setUrgeCount(order.getUrgeCount() == null ? 0 : order.getUrgeCount())
                    .setAdminCoordinated(coordinated.contains(order.getId()))
                    .setCreateTime(order.getCreateTime());
        }).toList();
    }

    /* ================================================================== */
    /* 13. 改派陪诊员（V3.1 · T7）                                         */
    /* ================================================================== */

    /**
     * 管理员把「还没人接」的订单改派给一位合格陪诊员（V3.1 · T7）。
     *
     * <h3>为什么只处理未接单订单</h3>
     *
     * <p>本端点<b>不改订单状态</b>（改完仍是 {@code PENDING}），因此不经过
     * 订单状态流转唯一入口（ADR-0010）——状态的唯一入口仍然是陪诊员接单那一步。
     * 已接单 / 服务中的订单要换人属纠纷处理，走既有管理员仲裁通道。
     * 把「换人」塞进状态机会出现两条改变订单归属的路径，
     * 事后没人说得清这笔单是谁在什么情况下换的人。</p>
     *
     * <h3>四件事在同一个事务里</h3>
     *
     * <p>条件更新订单 → 写履约事件 {@code ORDER_REASSIGNED} → 写操作审计 → 发三方站内信。
     * 任何一步失败整体回滚：只改了订单却没留事件，管理端「已协调」标记就永远点不亮，
     * 下一位管理员会以为这一单还没人管。</p>
     *
     * @throws org.company.nianglin.exception.BusinessException
     *         3001 订单不存在 · 3010 不可改派（含并发失败）· 2007 目标不存在
     *         · 2003 目标资质未过 · 2011 目标健康证已过期 · 6003 理由命中医疗建议词表（CONTENT_SENSITIVE）
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public ReassignResultVO reassign(Long id, OrderReassignDTO dto) {
        // ① 订单存在
        CompanionOrder order = orderMapper.selectById(id);
        if (order == null) {
            throw new BusinessException(ResultCode.ORDER_NOT_FOUND);
        }
        // 理由的合规校验排在订单存在之后（spec §2.7「前置校验顺序固定」以 ① 打头）：
        // 「订单不存在 + 理由含违禁词」应当报 3001（订单没了，查订单这件事没意义），
        // 而不是先被 6003 拦下 —— 后者会让调用方误以为是自己那句话有问题。
        String reason = normalizeReassignReason(dto.getReason());
        // ② 只处理「仍是待接单」的订单（P0-1 放宽：不再要求「尚无接单人」）
        //
        // 旧语义是「待接单 **且** 无人接单」，于是两个后果：① 被指派过的单仍留在公共大厅，
        // 任何人都能抢走，管理员的指派形同虚设；② 被指派人一旦拒单（拒单不清接单人），
        // 这张单就再也改派不了 —— 管理员只剩打电话协调。
        // 现在的语义一句话说清：只要订单仍是 PENDING，管理员就可以改派，无论当前有没有被指派人。
        boolean pending = OrderStatus.PENDING.name().equals(order.getStatus());
        if (!pending) {
            throw new BusinessException(ResultCode.ORDER_NOT_REASSIGNABLE);
        }
        // 改派前的接单人快照：现在可能非 null（原被指派人），
        // 通知与事件都要用它 —— 漏掉原陪诊员，他会一直以为自己还背着这一单
        Long fromCompanionId = order.getCompanionId();

        // ③-⑥ 目标陪诊员必须合格
        CompanionProfile target = requireReassignableCompanion(dto.getCompanionId(), id);

        // 与陪诊员抢单竞争的唯一保护：条件是「仍是待接单」。
        // 抢单走的是乐观锁（version），改派走的是这条 WHERE + 显式递增 version ——
        // 两者更新同一行，数据库保证只有一个能改成功，败者拿 3010 / 3003
        // （兑现 ADR-0012「改派与抢单只有一个成功」）。
        // ⚠️ version 用 setSql 递增而不是 updateById 的 @Version：
        //    这里传的是 null 实体（只更新几列），乐观锁插件拿不到旧版本号，
        //    用「预读值 + 1」会在并发下把两个请求写成同一个版本 —— 计数少加一次。
        //    SQL 侧自增由数据库保证原子性，与 FulfillmentServiceImpl 的 urge_count 同理。
        int rows = orderMapper.update(null, Wrappers.<CompanionOrder>lambdaUpdate()
                .set(CompanionOrder::getCompanionId, target.getUserId())
                .eq(CompanionOrder::getId, id)
                .eq(CompanionOrder::getStatus, OrderStatus.PENDING.name())
                .setSql("version = version + 1"));
        if (rows == 0) {
            throw new BusinessException(ResultCode.ORDER_NOT_REASSIGNABLE,
                    "订单刚被接走或已被改派，请刷新后重试");
        }

        LocalDateTime now = LocalDateTime.now();
        // 风险等级本操作不改，只在事件里留下「改派发生在哪个等级」
        FulfillmentRisk risk = FulfillmentRisk.of(order.getFulfillmentRisk());
        if (risk == null) {
            risk = FulfillmentRisk.NORMAL;
        }

        writeReassignEvent(id, risk, SecurityUtils.currentUserId(), reason, now,
                fromCompanionId, target.getUserId());

        // 审计的 before / after 记的是**陪诊员**而不是订单状态：本操作不改状态，
        // 两栏都写 PENDING 会让这条日志读起来像「什么都没发生」
        operLogRecorder.record(OperType.REASSIGN_ORDER, OperTargetType.ORDER, id,
                order.getOrderNo(),
                fromCompanionId == null ? "未指派" : String.valueOf(fromCompanionId),
                String.valueOf(target.getUserId()),
                "管理员改派：" + reason);

        notifyReassign(order, target, fromCompanionId);

        log.info("管理员改派完成 | orderId={} | {} → {} | adminId={}",
                id, fromCompanionId, target.getUserId(), SecurityUtils.currentUserId());
        return ReassignResultVO.of(id, fromCompanionId, target.getUserId(), risk.name());
    }

    /**
     * 目标陪诊员的合格判定（V3.1 · T7 的 REFACTOR 落点）。
     *
     * <p>四条要求收敛到这一个方法里，避免在主流程上散成四段 {@code if}
     * ——那样迟早会出现「改派判了三条、批量脚本判了四条」的分叉。</p>
     *
     * <p>四条按<b>代价从低到高</b>排序：存在性 → 资质 → 接单状态 → 拒单记录。
     * 前两条是纯读，后两条才碰档案与拒单表。</p>
     */
    private CompanionProfile requireReassignableCompanion(Long companionId, Long orderId) {
        // ⚠️ companionId 的口径是**用户 ID**（OrderReassignDTO / docs/api/08-admin.md /
        // 前端 fulfillment.vue 传的都是 sys_user.id），而 companion_profile 的主键 id
        // 是**档案 ID**，两者是不同的 ID 空间 —— 种子数据里 profile.id=601 对应 user_id=301。
        // 用 selectById 会拿 301 去查档案主键：查不到就是 2007；更糟的是两个空间撞号时
        // 会把订单改派给完全不相干的人。全仓其余档案查询一律走 CompanionProfile::getUserId，
        // 这里必须同口径，否则就是那个唯一的不一致。
        CompanionProfile target = companionProfileMapper.selectOne(
                Wrappers.<CompanionProfile>lambdaQuery()
                        .eq(CompanionProfile::getUserId, companionId));
        if (target == null) {
            throw new BusinessException(ResultCode.COMPANION_NOT_FOUND);
        }
        AuditStatus auditStatus = AuditStatus.of(target.getAuditStatus());
        if (auditStatus == null || !auditStatus.isApproved()) {
            // 资质没过审的账号不能被强行指派：这是绕过审核流程的后门。
            // 档案缺资质字段（null）同样不放行，与 requireApprovedCompanion 同一口径
            throw new BusinessException(ResultCode.COMPANION_NOT_AUDITED);
        }
        // 同口径的第二道闸：审过了但健康证已过期，一样不能被改派（V5 · C1）
        LocalDate certExpire = target.getHealthCertExpire();
        if (certExpire != null && certExpire.isBefore(LocalDate.now())) {
            throw new BusinessException(ResultCode.HEALTH_CERT_EXPIRED, "目标陪诊员健康证已过期");
        }
        // 接单资格走 isAccepting() 这个唯一判定入口，不写 "AVAILABLE".equals(...) 的裸比较：
        // 将来再加一个「忙但可接」的状态，散落的字符串比较会漏掉它。
        // 状态为 null（档案缺字段）同样视为不可接单，不放行
        WorkStatus workStatus = WorkStatus.of(target.getWorkStatus());
        if (workStatus == null || !workStatus.isAccepting()) {
            // 指派给一个已经关掉接单开关的人，等于把这单再挂回无人认领
            throw new BusinessException(ResultCode.ORDER_NOT_REASSIGNABLE,
                    "目标陪诊员当前不在接单状态");
        }
        Long rejected = orderRejectLogMapper.selectCount(Wrappers.<OrderRejectLog>lambdaQuery()
                .eq(OrderRejectLog::getOrderId, orderId)
                .eq(OrderRejectLog::getCompanionId, companionId));
        if (rejected != null && rejected > 0) {
            // 他拒过这一单，再指派回去只会被再拒一次，
            // 而家属在这一轮里多等的正是这十几分钟
            throw new BusinessException(ResultCode.ORDER_NOT_REASSIGNABLE,
                    "目标陪诊员曾拒绝过该订单");
        }
        return target;
    }

    /** 改派理由：过合规词表 + 规整空白（与催单备注同一份词表） */
    private static String normalizeReassignReason(String reason) {
        String text = reason == null ? "" : reason.trim();
        String hit = ComplianceCheckUtil.firstHit(text);
        if (hit != null) {
            throw new BusinessException(ResultCode.CONTENT_SENSITIVE,
                    "改派理由包含不合规表述（" + hit + "），请修改后重试");
        }
        return text;
    }

    /**
     * 改派履约事件。
     *
     * <p>备注里带「从谁改到谁」（P0-1）：原接单人为空时记「未指派」。
     * 只有这一条事件流水能还原调度过程 —— 订单表上的 {@code companion_id} 只留结果，
     * 不留「谁换掉了谁」。</p>
     */
    private void writeReassignEvent(Long orderId, FulfillmentRisk risk,
                                    Long adminId, String reason, LocalDateTime now,
                                    Long fromCompanionId, Long toCompanionId) {
        OrderFulfillmentEvent event = new OrderFulfillmentEvent();
        event.setOrderId(orderId);
        event.setEventType(FulfillmentEventType.ORDER_REASSIGNED.name());
        // 改派不改风险，前后等级相同；这样事件流里这一条仍能读出「当时是什么等级」
        event.setFromRisk(risk.name());
        event.setToRisk(risk.name());
        event.setTriggerSource(TriggerSource.ADMIN.name());
        event.setOperatorId(adminId);
        event.setOperatorRole(RoleConstants.ADMIN);
        event.setRemark(reason + " | 指派：" + (fromCompanionId == null ? "未指派" : fromCompanionId)
                + " → " + toCompanionId);
        event.setOperateTime(now);
        fulfillmentEventMapper.insert(event);
    }

    /**
     * 三方通知：下单家属 / 目标陪诊员 / 原陪诊员。
     *
     * <p>三方各发各的措辞（{@code audience} 占位符区分）：家属要知道「已经安排好了」，
     * 目标要知道「有一单在等你去接」，原陪诊员要知道「这单换人了」。
     * 用一条模板三个人看，只会让其中两方读到跟自己无关的信息。</p>
     */
    private void notifyReassign(CompanionOrder order, CompanionProfile target, Long fromCompanionId) {
        Long orderId = order.getId();

        messageService.send(order.getFamilyId(), MessageType.ORDER_REASSIGNED, orderId,
                reassignParams(order, "FAMILY"));
        messageService.send(target.getUserId(), MessageType.ORDER_REASSIGNED, orderId,
                reassignParams(order, "COMPANION"));

        if (fromCompanionId != null && !fromCompanionId.equals(target.getUserId())) {
            messageService.send(fromCompanionId, MessageType.ORDER_REASSIGNED, orderId,
                    reassignParams(order, "FORMER_COMPANION"));
        }
    }

    /**
     * 改派通知的模板参数：三方只有 {@code audience} 不同，其余占位符一样。
     *
     * <p>三段各写一遍的话，改模板字段时要记得改三处 ——
     * 漏掉一处就会发出一封缺占位符的站内信，而那封信没人会告诉你。</p>
     */
    private static Map<String, Object> reassignParams(CompanionOrder order, String audience) {
        Map<String, Object> params = new HashMap<>(4);
        params.put("orderNo", order.getOrderNo());
        params.put("audience", audience);
        return params;
    }

    /* ================================================================== */
    /* 内部：装配                                                          */
    /* ================================================================== */

    /**
     * 批量装配管理端订单列表项。
     *
     * <p>三次批量查询（老人 / 陪诊员姓名 / 投诉映射）覆盖整页，
     * <b>不做逐条查询</b>：一页 20 条若逐条查，就是 60 次往返。</p>
     */
    private List<AdminOrderVO> toAdminOrderVos(List<CompanionOrder> orders) {
        if (orders.isEmpty()) {
            return List.of();
        }

        // 姓名 / 年龄口径统一走 OrderView：本方法原先自己拉老人档案 + 自己拼陪诊员 Map，
        // 与家属列表、结算、导出各写一遍（且脱敏时机不一致）
        OrderView.Batch batch = orderView.load(orders);

        List<Long> orderIds = orders.stream().map(CompanionOrder::getId).toList();
        Map<Long, Long> complaintIds = new HashMap<>();
        for (Map<String, Object> row : adminReadMapper.selectLatestComplaintIds(orderIds)) {
            Object orderId = row.get("orderId");
            Object complaintId = row.get("complaintId");
            if (orderId != null && complaintId != null) {
                complaintIds.put(((Number) orderId).longValue(), ((Number) complaintId).longValue());
            }
        }

        List<AdminOrderVO> records = new ArrayList<>(orders.size());
        for (CompanionOrder order : orders) {
            OrderVO base = OrderVO.ofList(order,
                    batch.elderName(order, OrderView.NameStyle.MASKED),
                    batch.elderAge(order),
                    batch.companionName(order, OrderView.NameStyle.MASKED));
            records.add(AdminOrderVO.of(base, complaintIds.get(order.getId()),
                    order.getArbitrateFlag(), order.getRefundFlag()));
        }
        return records;
    }

    /** 关联订单数：一次查询覆盖整页用户 */
    private Map<Long, Integer> orderCountsOf(Collection<Long> userIds) {
        Map<Long, Integer> counts = new HashMap<>();
        if (userIds == null || userIds.isEmpty()) {
            return counts;
        }
        for (Map<String, Object> row : adminReadMapper.selectOrderCountsByUserIds(userIds)) {
            Object uid = row.get("uid");
            Object cnt = row.get("cnt");
            if (uid != null && cnt != null) {
                counts.put(((Number) uid).longValue(), ((Number) cnt).intValue());
            }
        }
        return counts;
    }

    /** 三种审核状态的数量；数量为 0 的状态也占位，前端角标才不会显示空白 */
    private Map<String, Long> auditStatusCounts() {
        Map<String, Long> counts = new LinkedHashMap<>();
        for (AuditStatus status : AuditStatus.values()) {
            counts.put(status.name(), 0L);
        }
        for (Map<String, Object> row : adminReadMapper.selectAuditStatusCounts()) {
            Object status = row.get("status");
            Object cnt = row.get("cnt");
            if (status != null && cnt != null) {
                counts.put(String.valueOf(status), ((Number) cnt).longValue());
            }
        }
        return counts;
    }

    private Map<Long, SysUser> loadUsers(Collection<Long> userIds) {
        Map<Long, SysUser> users = new HashMap<>();
        Set<Long> distinct = new LinkedHashSet<>(userIds);
        distinct.remove(null);
        if (distinct.isEmpty()) {
            return users;
        }
        for (SysUser user : sysUserMapper.selectList(Wrappers.<SysUser>lambdaQuery()
                .in(SysUser::getId, distinct)
                .select(SysUser::getId, SysUser::getUsername, SysUser::getPhone))) {
            users.put(user.getId(), user);
        }
        return users;
    }

    /* ================================================================== */
    /* 内部：查询条件                                                        */
    /* ================================================================== */

    /**
     * 管理端订单与用户列表的筛选条件（<b>导出复用同一份</b>）。
     *
     * <p>文档 §6 的验收项是「导出的数据必须与页面上当前筛选结果一致」。
     * 把筛选逻辑抽成方法、导出直接调用，是让这条验收项
     * <b>在结构上不可能被违反</b>的唯一办法 —— 两端各写一套时，
     * 差异只在某些条件组合下暴露，属于最难发现的一类 bug。</p>
     */
    private LambdaQueryWrapper<SysUser> userWrapper(AdminUserQuery query) {
        LambdaQueryWrapper<SysUser> wrapper = Wrappers.lambdaQuery();
        if (StringUtils.hasText(query.getRole())) {
            if (RoleConstants.Role.of(query.getRole()) == null) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "角色取值不合法：" + query.getRole());
            }
            wrapper.eq(SysUser::getRole, query.getRole().trim().toUpperCase());
        }
        if (StringUtils.hasText(query.getStatus())) {
            wrapper.eq(SysUser::getStatus, query.getStatus().trim().toUpperCase());
        }
        if (StringUtils.hasText(query.getKeyword())) {
            String keyword = query.getKeyword().trim();
            wrapper.and(w -> w.like(SysUser::getUsername, keyword)
                    .or().like(SysUser::getNickname, keyword)
                    .or().like(SysUser::getRealName, keyword)
                    .or().like(SysUser::getPhone, keyword));
        }
        applyRange(wrapper, SysUser::getCreateTime, query.getStartDate(), query.getEndDate(), "注册时间");
        return wrapper.orderByDesc(SysUser::getCreateTime).orderByDesc(SysUser::getId);
    }

    /** 管理端订单列表的筛选条件（导出复用同一份） */
    private LambdaQueryWrapper<CompanionOrder> orderWrapper(AdminOrderQuery query) {
        LambdaQueryWrapper<CompanionOrder> wrapper = Wrappers.lambdaQuery();
        if (StringUtils.hasText(query.getStatus())) {
            List<String> statuses = new ArrayList<>();
            for (String raw : query.getStatus().split(",")) {
                String value = raw.trim();
                if (value.isEmpty()) {
                    continue;
                }
                OrderStatus status = OrderStatus.of(value);
                if (status == null) {
                    throw new BusinessException(ResultCode.PARAM_ERROR, "订单状态取值不合法：" + value);
                }
                statuses.add(status.name());
            }
            if (!statuses.isEmpty()) {
                wrapper.in(CompanionOrder::getStatus, statuses);
            }
        }
        if (StringUtils.hasText(query.getKeyword())) {
            String keyword = query.getKeyword().trim();
            wrapper.and(w -> w.like(CompanionOrder::getOrderNo, keyword)
                    .or().like(CompanionOrder::getHospital, keyword));
        }
        applyRange(wrapper, CompanionOrder::getCreateTime, query.getStartDate(), query.getEndDate(), "下单时间");
        // P1-3：按仲裁判定筛选。
        // arbitrate_flag 的语义是「本次仲裁判了陪诊员有责」（不是「是否经过仲裁」），
        // 所以这个条件筛出来的是「被判过违规的订单」，正是管理员要批量跟进的那批。
        if (query.getArbitrateFlag() != null) {
            wrapper.eq(CompanionOrder::getArbitrateFlag, query.getArbitrateFlag() ? 1 : 0);
        }
        if (Boolean.TRUE.equals(query.getHasComplaint())) {
            // 用子查询而不是「先查投诉再 IN 订单 ID」：投诉量可能上千，
            // 拼进 IN 列表既慢又可能在极端情况下超出 SQL 长度限制
            wrapper.inSql(CompanionOrder::getId,
                    "SELECT order_id FROM complaint WHERE deleted = 0");
        }
        return wrapper.orderByDesc(CompanionOrder::getCreateTime).orderByDesc(CompanionOrder::getId);
    }

    private void applyAuditStatus(LambdaQueryWrapper<CompanionAuditRecord> wrapper, String auditStatus) {
        if (!StringUtils.hasText(auditStatus)) {
            return;
        }
        AuditStatus status = AuditStatus.of(auditStatus);
        if (status == null) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "审核状态取值不合法：" + auditStatus);
        }
        wrapper.eq(CompanionAuditRecord::getAuditStatus, status.name());
    }

    /**
     * 资质申请的「姓名 / 手机号」模糊搜索。
     *
     * <p>手机号不在 {@code companion_audit_record} 上（那张表只存申请材料），
     * 所以必须先按手机号在 {@code sys_user} 里查出候选用户 ID，再回过来筛申请记录。
     * 候选人集合为空时<b>只 retain 姓名条件</b>，不能写成
     * {@code IN ()} —— 那是语法错误，会让整个接口 500。</p>
     */
    private void applyKywordOnApplicant(LambdaQueryWrapper<CompanionAuditRecord> wrapper, String keyword) {
        if (!StringUtils.hasText(keyword)) {
            return;
        }
        String kw = keyword.trim();
        List<Long> candidateIds = sysUserMapper.selectList(Wrappers.<SysUser>lambdaQuery()
                        .and(w -> w.like(SysUser::getPhone, kw).or().like(SysUser::getUsername, kw))
                        .select(SysUser::getId))
                .stream().map(SysUser::getId).toList();

        if (candidateIds.isEmpty()) {
            wrapper.like(CompanionAuditRecord::getRealName, kw);
            return;
        }
        wrapper.and(w -> w.like(CompanionAuditRecord::getRealName, kw)
                .or().in(CompanionAuditRecord::getApplicantUserId, candidateIds));
    }

    private void applySubmitTimeRange(LambdaQueryWrapper<CompanionAuditRecord> wrapper,
                                      String startDate, String endDate) {
        applyRange(wrapper, CompanionAuditRecord::getSubmitTime, startDate, endDate, "提交时间");
    }

    /**
     * 通用日期区间条件：{@code [startDate 00:00, endDate 23:59:59]}。
     *
     * <p>结束日用 {@code le 23:59:59.999999999} 而不是 {@code lt 次日 00:00}：
     * 两种写法等价，但前者与「含当天」这句业务描述在代码上长得更像，
     * 审阅时不必在脑子里做一次换日换算。</p>
     */
    private <T> void applyRange(LambdaQueryWrapper<T> wrapper,
                                com.baomidou.mybatisplus.core.toolkit.support.SFunction<T, ?> column,
                                String startDate, String endDate, String field) {
        LocalDate start = parseDate(startDate, field + "起");
        LocalDate end = parseDate(endDate, field + "止");
        if (start != null && end != null && start.isAfter(end)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, field + "区间的开始日期不能晚于结束日期");
        }
        if (start != null) {
            wrapper.ge(column, start.atStartOfDay());
        }
        if (end != null) {
            wrapper.le(column, end.atTime(23, 59, 59));
        }
    }

    /* ================================================================== */
    /* 内部：文本与 JSON                                                   */
    /* ================================================================== */

    private SysUser requireUser(Long id) {
        SysUser user = sysUserMapper.selectById(id);
        if (user == null) {
            throw new BusinessException(ResultCode.NOT_FOUND, "用户不存在");
        }
        return user;
    }

    /** 解密后立即脱敏；明文不离开本方法 */
    private String maskedIdCard(String cipherText) {
        if (!StringUtils.hasText(cipherText)) {
            return null;
        }
        return MaskUtil.idCard(AesUtil.decrypt(cipherText, securityProperties.idCardKey()));
    }

    /** 解析证件 JSON；内容损坏时按空处理，不让一条脏数据把列表打挂 */
    private List<AuditApplicationVO.Certificate> parseCertificates(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            List<CertificateItem> parsed = objectMapper.readValue(json,
                    new TypeReference<List<CertificateItem>>() {
                    });
            if (parsed == null) {
                return List.of();
            }
            List<AuditApplicationVO.Certificate> result = new ArrayList<>(parsed.size());
            for (CertificateItem item : parsed) {
                if (item == null) {
                    continue;
                }
                result.add(new AuditApplicationVO.Certificate()
                        .setName(item.getName())
                        .setUrl(item.getUrl()));
            }
            return result;
        } catch (Exception e) {
            log.warn("证件材料 JSON 解析失败，已按空处理 | len={} | {}", json.length(), e.getMessage());
            return List.of();
        }
    }

    /** 解析投诉证据 JSON；内容损坏时按空处理 */
    private List<String> parseEvidence(String json) {
        if (!StringUtils.hasText(json)) {
            return List.of();
        }
        try {
            List<String> parsed = objectMapper.readValue(json, new TypeReference<List<String>>() {
            });
            return parsed == null ? List.of() : parsed;
        } catch (Exception e) {
            log.warn("投诉证据 JSON 解析失败，已按空处理 | len={} | {}", json.length(), e.getMessage());
            return List.of();
        }
    }

    private static LocalDate parseDate(String value, String field) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        try {
            return LocalDate.parse(value.trim());
        } catch (DateTimeParseException e) {
            throw new BusinessException(ResultCode.PARAM_ERROR, field + " 日期格式应为 yyyy-MM-dd");
        }
    }

    private static String trimmed(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    /** 由出生日期算年龄；出生日期缺失返回 {@code null} */
    private static Integer ageOf(ElderProfile elder) {
        return OrderView.ageOf(elder);
    }
}
