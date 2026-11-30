package org.company.nianglin.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.company.nianglin.common.PageQuery;
import org.company.nianglin.common.PageResult;
import org.company.nianglin.common.ResultCode;
import org.company.nianglin.config.FulfillmentProperties;
import org.company.nianglin.config.MatchingProperties;
import org.company.nianglin.constant.AuditStatus;
import org.company.nianglin.constant.CheckinNode;
import org.company.nianglin.constant.FulfillmentRisk;
import org.company.nianglin.constant.MessageType;
import org.company.nianglin.constant.OperationParam;
import org.company.nianglin.constant.OrderStatus;
import org.company.nianglin.constant.PaymentStatus;
import org.company.nianglin.constant.RedisKeyConstants;
import org.company.nianglin.constant.RoleConstants;
import org.company.nianglin.constant.WorkStatus;
import org.company.nianglin.dto.OrderCancelDTO;
import org.company.nianglin.dto.OrderCompleteDTO;
import org.company.nianglin.dto.OrderCreateDTO;
import org.company.nianglin.dto.OrderHallQuery;
import org.company.nianglin.dto.OrderQuery;
import org.company.nianglin.dto.OrderRejectDTO;
import org.company.nianglin.entity.CompanionOrder;
import org.company.nianglin.entity.OrderCheckin;
import org.company.nianglin.entity.CompanionProfile;
import org.company.nianglin.entity.ElderProfile;
import org.company.nianglin.entity.OrderRejectLog;
import org.company.nianglin.entity.OrderStatusLog;
import org.company.nianglin.entity.ServiceSku;
import org.company.nianglin.entity.SysUser;
import org.company.nianglin.exception.BusinessException;
import org.company.nianglin.mapper.CompanionOrderMapper;
import org.company.nianglin.mapper.OrderCheckinMapper;
import org.company.nianglin.mapper.CompanionProfileMapper;
import org.company.nianglin.mapper.ElderProfileMapper;
import org.company.nianglin.mapper.OrderReadMapper;
import org.company.nianglin.mapper.OrderRejectLogMapper;
import org.company.nianglin.mapper.OrderStatusLogMapper;
import org.company.nianglin.mapper.ServiceSkuMapper;
import org.company.nianglin.mapper.SysUserMapper;
import org.company.nianglin.service.MatchingService;
import org.company.nianglin.service.support.OrderTransitionService;
import org.company.nianglin.security.LoginUser;
import org.company.nianglin.security.SecurityUtils;
import org.company.nianglin.service.ElderService;
import org.company.nianglin.service.FulfillmentService;
import org.company.nianglin.service.MessageService;
import org.company.nianglin.service.OperationParamService;
import org.company.nianglin.service.OrderFeeItemService;
import org.company.nianglin.service.OrderService;
import org.company.nianglin.service.ServiceSkuService;
import org.company.nianglin.util.ComplianceCheckUtil;
import org.company.nianglin.util.RegionCodeResolver;
import org.company.nianglin.service.support.matching.MatchingWeights;
import org.company.nianglin.service.support.matching.OrderMatchRank;
import org.company.nianglin.util.MaskUtil;
import org.company.nianglin.vo.HallConfigVO;
import org.company.nianglin.vo.OrderAcceptResultVO;
import org.company.nianglin.vo.OrderCreateResultVO;
import org.company.nianglin.vo.OrderFulfillmentVO;
import org.company.nianglin.vo.OrderFlowResultVO;
import org.company.nianglin.vo.OrderRecommendVO;
import org.company.nianglin.vo.OrderTimelineVO;
import org.company.nianglin.vo.OrderVO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 陪诊订单服务实现。
 *
 * <h3>这个类里最需要读懂的三件事</h3>
 *
 * <ol>
 *   <li><b>状态判断的顺序</b>：每个流转方法都是
 *       「先判状态（{@code 3002}）→ 再判身份（{@code 4003} / {@code 3004}）」。
 *       反过来写的话，对一张 {@code PENDING} 的单子调用「完成服务」会得到
 *       「您不是该订单的陪诊员」—— 而待接单的订单根本没有陪诊员，
 *       这句话既没有信息量，也把验收标准里的「跳级调用返回 3002」变成了 4003。</li>
 *   <li><b>两种并发写入各自解决的问题</b>：接单用 {@code @Version} 乐观锁，
 *       因为它的失败要区分「被抢先」（{@code 3003}）；其余流转用
 *       {@code WHERE status = 期望状态} 的条件更新，因为它们的失败统一就是
 *       「状态不对」（{@code 3002}）。两者都是原子的，都不能退化成先查后改。</li>
 *   <li><b>列表的名字是批量补上的</b>：订单表不存老人姓名与陪诊员姓名（M1 的表结构如此），
 *       一页 10 条订单若逐条查档案就是 20 次查询。这里统一按 ID 集合批量取，
 *       把一页的查询数固定成 3 次（订单 1 + 老人 1 + 陪诊员 1）。</li>
 * </ol>
 *
 * @author 银龄伴诊团队
 * @since M4
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrderServiceImpl implements OrderService {

    /** 订单号前缀，格式 NL + yyyyMMdd + 6 位当日序列 */
    private static final String ORDER_NO_PREFIX = "NL";
    private static final DateTimeFormatter ORDER_DAY_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final int ORDER_NO_SEQ_WIDTH = 6;
    /** 序列段在订单号里的起始位置（1-based）：前缀 2 位 + 日期 8 位之后 */
    private static final int ORDER_NO_SEQ_START = ORDER_NO_PREFIX.length() + 8 + 1;
    /** 序列 key 保留 2 天：跨零点后旧 key 自然过期，不必手动清理 */
    private static final Duration ORDER_SEQ_TTL = Duration.ofDays(2);
    /** 发号的最大尝试次数：撞号只可能是计数器被重建，正常第二次必成 */
    private static final int ORDER_NO_MAX_ATTEMPTS = 3;

    /**
     * 「抬升到至少 floor，再自增并返回新值」的原子脚本。
     *
     * <p>低于当前值时不回退 —— 序列计数器只能往前走，否则会把已发出的号重发一遍。</p>
     */
    private static final DefaultRedisScript<Long> RAISE_SEQ_SCRIPT = new DefaultRedisScript<>(
            "local cur = tonumber(redis.call('GET', KEYS[1]) or '0') "
                    + "local floor = tonumber(ARGV[1]) "
                    + "if cur < floor then redis.call('SET', KEYS[1], floor) end "
                    + "return redis.call('INCR', KEYS[1])",
            Long.class);

    // 服务费不再有类常量（ADR-0025）：基数与加价额已迁到 service_sku 行上，
    // 公式本体在 ServiceSkuServiceImpl#calcFee。保留常量就等于两份真源，
    // 而两份真源必然有一份先过期 —— 对账场景下「差一分钱」是要被追问的。

    private static final int MAX_SERVICE_PHOTOS = 6;

    private final CompanionOrderMapper orderMapper;
    private final OrderStatusLogMapper statusLogMapper;
    private final OrderRejectLogMapper rejectLogMapper;
    private final ElderProfileMapper elderProfileMapper;
    private final CompanionProfileMapper companionProfileMapper;
    private final SysUserMapper sysUserMapper;
    private final OrderReadMapper orderReadMapper;
    private final ElderService elderService;
    private final MessageService messageService;
    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    /** 订单状态流转唯一入口（ADR-0010）——本类所有改状态的路径都必须经由它 */
    private final OrderTransitionService orderTransitionService;
    private final OrderFeeItemService orderFeeItemService;
    /** 履约保障（V3.1）——下单登记事件与风险扫描；不改订单状态 */
    private final FulfillmentService fulfillmentService;
    /** 履约保障配置（V3.1 · T1）——大厅缺省排序键取自 nianglin.fulfillment.hall-default-sort */
    private final FulfillmentProperties fulfillmentProperties;

    /**
     * 运营参数服务（V4 · P2-3）；纯单测未注入时为 {@code null}，
     * 回落 {@link FulfillmentProperties#getUrgeCooldownMinutes()}。
     */
    @Autowired(required = false)
    private OperationParamService operationParamService;
    /** 智能调度（V3.4）——大厅五维加权排序与候选推荐 */
    private final MatchingService matchingService;
    /** 智能调度配置（V3.4 · T3）——大厅候选集上限等 */
    private final MatchingProperties matchingProperties;
    /**
     * 打卡记录（closure-2026-11 · P0-3）——完成服务的留痕校验。
     *
     * <p>放在构造参数<b>末尾</b>是为了不改动既有位置参数调用的顺序：
     * 本类有 5 处测试用位置参数构造它，中间插一个会让所有调用点静默错位。</p>
     */
    private final OrderCheckinMapper orderCheckinMapper;

    /**
     * 服务商品与报价（ADR-0025）——下单时取 SKU、算快照价、读必填节点集。
     *
     * <p>放在构造参数<b>末尾</b>：本类有 5 处测试用位置参数构造它，
     * 中间插一个会让所有调用点静默错位（同 {@code orderCheckinMapper} 的注释）。</p>
     */
    private final ServiceSkuService serviceSkuService;

    /**
     * 读 SKU 行本身（不是报价）——完结校验要拿 {@code required_nodes}。
     *
     * <p>不放进 {@code ServiceSkuService} 是因为那里全是**展示面**口径（VO / 报价），
     * 而这里是履约校验内部的读取。混在一起会让接口越来越肥且越来越难测。
     */
    private final ServiceSkuMapper serviceSkuMapper;

    /**
     * 「完成服务前必须有打卡留痕」开关（closure-2026-11 · P0-3）。
     *
     * <p>默认<b>开</b>。用 {@link Boolean} 而不是 {@code boolean}：纯 Mockito 单测不起容器，
     * 字段保持 {@code null}，而 {@code null} 必须被当成「开」——
     * 否则默认值会随「有没有 Spring 容器」而变，同一条规则在测试与生产里表现不同。</p>
     *
     * <p>关闭只用于历史数据回填与极端场景应急。</p>
     */
    @Value("${nianglin.execution.require-checkin-on-complete:true}")
    private Boolean requireCheckinOnComplete;

    /* ================================================================== */
    /* 1. 创建订单                                                         */
    /* ================================================================== */

    /**
     * 下单幂等键的 TTL（10 分钟）。
     *
     * <p>权衡：太短挡不住长重试，太长占内存。「弱网下用户重试」通常在 1 分钟内，
     * 10 分钟足够。</p>
     */
    private static final Duration IDEMPOTENCY_TTL = Duration.ofMinutes(10);

    /** 幂等键长度上限（与聊天侧 clientMsgId 一致） */
    private static final int MAX_IDEMPOTENCY_KEY_LENGTH = 64;

    @Override
    @Transactional(rollbackFor = Exception.class)
    public OrderCreateResultVO create(OrderCreateDTO dto) {
        return create(dto, null);
    }

    /**
     * 创建订单（带幂等键；closure-2026-11 · P2-4）。
     *
     * <p>弱网下前端重试会产生两笔独立订单 —— 订单号每次都新生成，两笔单都是合法的，
     * 唯一约束挡不住。幂等键让同一个键的重复提交<b>返回同一笔订单</b>。</p>
     *
     * <p>三个分支：</p>
     * <ol>
     *   <li>抢到锁 → 正常下单，把 orderId 写进结果缓存；</li>
     *   <li>没抢到锁 + 有结果缓存 → 返回<b>同一笔</b>订单（幂等成功）；</li>
     *   <li>没抢到锁 + 无结果缓存 → 第一次还在处理中 → {@code 409}。</li>
     * </ol>
     *
     * <p><b>Redis 不可用时放行</b>（与用药草稿的 {@code SET NX} 降级口径一致）：
     * 「因为缓存故障下单不了」比「可能重复下单」糟糕得多。</p>
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public OrderCreateResultVO create(OrderCreateDTO dto, String idempotencyKey) {
        String key = normalizeIdempotencyKey(idempotencyKey);
        if (key == null) {
            return doCreate(dto);
        }
        LoginUser me = SecurityUtils.currentUser();
        String lockKey = RedisKeyConstants.orderIdempotency(me.userId(), key);
        if (!acquireIdempotencyLock(lockKey)) {
            OrderCreateResultVO cached = readIdempotentResult(me.userId(), key);
            if (cached != null) {
                return cached;
            }
            throw new BusinessException(ResultCode.CONFLICT, "请求正在处理中，请稍候再试");
        }
        try {
            OrderCreateResultVO result = doCreate(dto);
            cacheIdempotentResult(me.userId(), key, result.getOrderId());
            return result;
        } catch (RuntimeException e) {
            // 第一次就失败：释放锁，否则这个键在 TTL 内都下单不了
            releaseIdempotencyLock(lockKey);
            throw e;
        }
    }

    /** 真正的下单逻辑（幂等分支之外） */
    private OrderCreateResultVO doCreate(OrderCreateDTO dto) {
        LoginUser me = SecurityUtils.currentUser();

        // 归属校验复用 M3：家属只能给自己绑定的老人下单（不是自己家的 → 2006 / 档案不存在 → 2001）
        ElderProfile elder = elderService.requireAccessible(dto.getElderId());

        // 服务商品（ADR-0025）——停用 / 不存在一律 3013，必填项由 SKU 决定
        ServiceSku sku = serviceSkuService.requireEnabled(dto.getServiceSkuId());
        String hospital = requireBySku(dto.getHospital(), sku, true,
                "请填写医院名称", sku.getName() + "需要指定医院");
        String department = requireBySku(dto.getDepartment(), sku, false,
                "请填写就诊科室", sku.getName() + "需要指定就诊科室");

        if (!dto.getVisitTime().isAfter(LocalDateTime.now())) {
            throw new BusinessException(ResultCode.ORDER_TIME_INVALID);
        }

        CompanionOrder order = new CompanionOrder();
        order.setOrderNo(nextOrderNo());
        order.setFamilyId(me.userId());
        order.setElderId(elder.getId());
        // 两个快照列：service_type 是 code（永答得出「当时是什么服务」），
        // service_sku_id 是关联（便于统计与配置追溯）。SKU 停用/改价都不影响本单。
        order.setServiceSkuId(sku.getId());
        order.setServiceType(sku.getSkuCode());
        order.setHospital(hospital);
        order.setDepartment(department);
        order.setVisitTime(dto.getVisitTime());
        order.setAddress(dto.getAddress().trim());
        // 区域码在**写入时**解析，而不是等匹配时再算：
        // V7 的回填只处理了「当时库里已有」的订单，此后新下的单如果这里不写，
        // service_region_code 永远是 NULL，区域维度只能走自由文本回退（只有 0 / 1 两档，
        // 算不出 V3.4 设计的「同市不同区 = 0.5」）。
        // 解析不出（地址里没有任何区县名）就留 null —— 与 V7 「映射不上的留空」同口径，不猜。
        order.setServiceRegionCode(RegionCodeResolver.resolve(dto.getAddress()));
        // 坐标成对归一：只传一个视为没传（半对坐标无法参与距离计算，
        // 留着只会让下游写「lat != null 但 lng == null」这种判断）
        BigDecimal[] point = normalizePoint(dto.getLongitude(), dto.getLatitude());
        order.setLongitude(point[0]);
        order.setLatitude(point[1]);
        order.setRemark(clearable(dto.getRemark()));
        order.setStatus(OrderStatus.PENDING.name());
        // 价格是**下单快照**（ADR-0025）：管理员日后调 SKU 价格不影响本单。
        // 不传 fee 时按 SKU 算；传了就按传的算（仅历史兼容，新代码不应依赖此行为）。
        order.setFee(resolveFee(dto.getFee(), sku, dto.getVisitTime()));
        order.setPaymentStatus(PaymentStatus.UNPAID.name());
        order.setArbitrateFlag(0);
        // 乐观锁字段必须显式给初值：@Version 参与 UPDATE 的 WHERE 条件，
        // 让它为 null 会让「第一次接单」永远匹配不上
        order.setVersion(0);
        // 履约风险显式给初值而不是依赖库默认值：实体随后会被回填进 VO，
        // 若这里留 null，create 的返回值与重新查库的值会对不上。
        order.setFulfillmentRisk(FulfillmentRisk.NORMAL.name());
        order.setUrgeCount(0);
        orderMapper.insert(order);

        writeStatusLog(order.getId(), null, OrderStatus.PENDING, me, "下单成功");
        notifyOrderCreated(order);
        // 履约事件与订单同事务：订单建了却没有「开始等」的时间戳，
        // 风险中心就永远只能显示一个孤立的等待时长
        fulfillmentService.registerCreated(order.getId(), me.userId(), order.getOrderNo());

        log.info("陪诊订单已创建 | orderId={} | orderNo={} | familyId={} | elderId={}",
                order.getId(), order.getOrderNo(), me.userId(), elder.getId());
        return OrderCreateResultVO.of(order);
    }

    /* ================================================================== */
    /* ================================================================== */
    /* 内部：下单幂等（P2-4）                                              */
    /* ================================================================== */

    /**
     * 归一化幂等键：空白视为「没传」，超长直接拒。
     *
     * <p>超长不截断 —— 截断会让两个不同的键撞成同一个，
     * 于是两笔不相干的订单被合并成同一笔，那比重复下单严重得多。</p>
     */
    private String normalizeIdempotencyKey(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String key = raw.trim();
        if (key.length() > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw new BusinessException(ResultCode.PARAM_ERROR,
                    "幂等键长度不能超过 " + MAX_IDEMPOTENCY_KEY_LENGTH + " 个字符");
        }
        return key;
    }

    /**
     * 抢幂等锁。
     *
     * <p>Redis 不可用时返回 {@code true}（放行）：缓存故障不该阻断下单 ——
     * 重复下单的后果是用户自己取消一笔，缓存故障的后果是用户下不了单。</p>
     */
    private boolean acquireIdempotencyLock(String lockKey) {
        try {
            return Boolean.TRUE.equals(redisTemplate.opsForValue()
                    .setIfAbsent(lockKey, "1", IDEMPOTENCY_TTL));
        } catch (Exception e) {
            log.warn("下单幂等锁不可用，本次放行 | key={} | {}", lockKey, e.getMessage());
            return true;
        }
    }

    /** 读回第一次下单的结果；没有结果 / 订单已不存在都返回 {@code null} */
    private OrderCreateResultVO readIdempotentResult(Long familyId, String key) {
        String cached;
        try {
            cached = redisTemplate.opsForValue()
                    .get(RedisKeyConstants.orderIdempotencyResult(familyId, key));
        } catch (Exception e) {
            log.warn("下单幂等结果读取失败，本次按未命中处理 | key={} | {}", key, e.getMessage());
            return null;
        }
        if (!StringUtils.hasText(cached)) {
            return null;
        }
        Long orderId;
        try {
            orderId = Long.valueOf(cached.trim());
        } catch (NumberFormatException e) {
            return null;
        }
        CompanionOrder order = orderMapper.selectById(orderId);
        if (order == null) {
            // 缓存指向的订单不存在（极少见：下单事务回滚）→ 自愈，删掉缓存
            deleteQuietly(RedisKeyConstants.orderIdempotencyResult(familyId, key));
            return null;
        }
        return OrderCreateResultVO.of(order);
    }

    /** 缓存第一次下单的订单 ID */
    private void cacheIdempotentResult(Long familyId, String key, Long orderId) {
        if (orderId == null) {
            return;
        }
        try {
            redisTemplate.opsForValue().set(
                    RedisKeyConstants.orderIdempotencyResult(familyId, key),
                    String.valueOf(orderId), IDEMPOTENCY_TTL);
        } catch (Exception e) {
            // 缓存失败不影响下单本身：最坏是下一次重试回 409，而不是下单失败
            log.warn("下单幂等结果缓存失败 | key={} | {}", key, e.getMessage());
        }
    }

    /** 释放幂等锁（第一次下单失败时调用） */
    private void releaseIdempotencyLock(String lockKey) {
        try {
            redisTemplate.delete(lockKey);
        } catch (Exception e) {
            log.warn("下单幂等锁释放失败（将由 TTL 兜底） | key={} | {}", lockKey, e.getMessage());
        }
    }

    private void deleteQuietly(String redisKey) {
        try {
            redisTemplate.delete(redisKey);
        } catch (Exception e) {
            log.warn("下单幂等结果缓存删除失败 | key={} | {}", redisKey, e.getMessage());
        }
    }

    /* 2. 我的订单列表                                                     */
    /* ================================================================== */

    @Override
    public PageResult<OrderVO> myOrders(OrderQuery query) {
        LoginUser me = SecurityUtils.currentUser();
        LambdaQueryWrapper<CompanionOrder> wrapper = Wrappers.lambdaQuery();

        String role = me.role();
        if (RoleConstants.FAMILY.equals(role)) {
            wrapper.eq(CompanionOrder::getFamilyId, me.userId());
        } else if (RoleConstants.COMPANION.equals(role)) {
            wrapper.eq(CompanionOrder::getCompanionId, me.userId());
        } else if (RoleConstants.ELDER.equals(role)) {
            List<Long> elderIds = myElderProfileIds(me.userId());
            if (elderIds.isEmpty()) {
                // 没有关联档案的老人账号看不到任何订单；也要提前返回，
                // 否则会拼出 `IN ()` 这种语法错误的 SQL
                return PageResult.empty(query.normalizedPage(), query.normalizedSize());
            }
            wrapper.in(CompanionOrder::getElderId, elderIds);
        } else if (!RoleConstants.ADMIN.equals(role)) {
            // 兜底默认拒绝：将来若新增角色却忘了在这里写数据范围，
            // 这个分支保证它看到的是空列表，而不是全库订单
            log.warn("未知角色的订单列表请求，已按空结果处理 | role={}", role);
            return PageResult.empty(query.normalizedPage(), query.normalizedSize());
        }
        // ADMIN 不加范围 = 全部订单（前端建议走 M9 的 /api/admin/order）

        List<String> statuses = parseStatuses(query.getStatus());
        if (!statuses.isEmpty()) {
            wrapper.in(CompanionOrder::getStatus, statuses);
        }
        // 列表按「下单日期」筛，与文档 §2 的参数说明一致
        applyDateRange(wrapper, CompanionOrder::getCreateTime, query.getStartDate(), query.getEndDate());
        if (query.getElderId() != null) {
            wrapper.eq(CompanionOrder::getElderId, query.getElderId());
        }
        if (StringUtils.hasText(query.getKeyword())) {
            String keyword = query.getKeyword().trim();
            wrapper.and(w -> w.like(CompanionOrder::getOrderNo, keyword)
                    .or().like(CompanionOrder::getHospital, keyword));
        }
        applySort(wrapper, query.getSortField(), query.getSortOrder());

        Page<CompanionOrder> page = orderMapper.selectPage(query.toMpPage(), wrapper);
        return toVoPage(page, false);
    }

    /* ================================================================== */
    /* 3. 待接单订单大厅                                                   */
    /* ================================================================== */

    /**
     * 大厅排序键白名单（V3.4）：排序键 → 排序维度。
     *
     * <p>V3.1 只开放 {@code RECOMMEND}（SQL 三级键），并把距离 / 时间匹配 / 收益优先
     * 三个维度留给 V3.4 —— 理由是当时 {@code service_area} / {@code available_time}
     * 还是自由文本，写死四种排序必然被推翻。</p>
     *
     * <p>V3.4 换成真正的五维加权引擎，开放 {@code DISTANCE} / {@code TIME_MATCH}；
     * {@code INCOME} <b>仍不开放</b> —— 没有真实结算金额口径（roadmap 决策 D8）。</p>
     *
     * <p>用映射表而不是 {@code if} / {@code switch} 分支：加新维度时，
     * 「白名单放行」与「排序实现」仍然是同一处改动，不会出现
     * 「放行了却没实现」这种半吊子状态。</p>
     */
    /** 「按加权总分排」的伪维度名（总分不是五维之一） */
    private static final String SORT_TOTAL = "TOTAL";

    private static final Map<String, String> HALL_SORTS = Map.of(
            "RECOMMEND", SORT_TOTAL,
            "DISTANCE", MatchingWeights.DIMENSION_DISTANCE,
            "TIME_MATCH", MatchingWeights.DIMENSION_TIME);

    @Override
    public PageResult<OrderVO> hall(OrderHallQuery query) {
        LoginUser me = SecurityUtils.currentUser();

        // 双重拦截的第二重：角色注解只能保证"是 COMPANION"，
        // 保证不了"资质已经审过了"。排序键的校验排它后面：
        // 没资质的人连大厅都进不去，先报 2003 比先报参数错更贴近他此刻遇到的问题
        CompanionProfile profile = requireApprovedCompanion(me.userId());
        // 收口 B · P0-2：接单开关必须在「能不能拿到新单」这件事上真正生效。
        // 不返回空列表而是拒绝 —— 空列表会让陪诊员以为「今天真没单」，
        // 而真相是「他自己关了接单」（与 resolveHallSortKey 同一取舍）。
        String rawStatus = profile.getWorkStatus();
        WorkStatus workStatus = WorkStatus.of(rawStatus);
        // 库里 work_status NOT NULL DEFAULT 'AVAILABLE'，null 只可能是尚未回填的
        // 快照对象（如单测夹具），按缺省「可接单」处理；非 null 的未知字面量一律拒绝。
        if (rawStatus != null && (workStatus == null || !workStatus.isAccepting())) {
            throw new BusinessException(ResultCode.COMPANION_NOT_ACCEPTING,
                    "当前处于" + WorkStatus.labelOf(rawStatus)
                            + "，看不到新订单；切回「可接单」即可恢复");
        }
        String sortKey = resolveHallSortKey(query.getSortBy());

        LambdaQueryWrapper<CompanionOrder> wrapper = Wrappers.<CompanionOrder>lambdaQuery()
                .eq(CompanionOrder::getStatus, OrderStatus.PENDING.name())
                // 收口 A · P0-1：指派单不进公共大厅。
                // 管理员改派后 companion_id 非空，这张单已经「有人负责」——
                // 留在大厅里会被其他陪诊员抢走，改派等于白做。
                // 被指派人经站内信（ORDER_REASSIGNED）进入订单详情接单，
                // 这个已知空窗在 docs/api/03-order.md §3 有登记。
                .isNull(CompanionOrder::getCompanionId)
                // 就诊时间已过的单子不再挂在大厅上：家属没取消，但陪诊员也接不了了
                .gt(CompanionOrder::getVisitTime, LocalDateTime.now())
                // 截断前先按就诊时间排，保证「留下哪几条」是确定的
                // （否则同一批订单每次刷新留下的候选都可能不同）
                .orderByAsc(CompanionOrder::getVisitTime)
                .orderByAsc(CompanionOrder::getId);

        List<Long> rejected = rejectedOrderIds(me.userId());
        if (!rejected.isEmpty()) {
            wrapper.notIn(CompanionOrder::getId, rejected);
        }

        if (StringUtils.hasText(query.getArea())) {
            wrapper.like(CompanionOrder::getAddress, query.getArea().trim());
        }
        if (StringUtils.hasText(query.getHospital())) {
            wrapper.like(CompanionOrder::getHospital, query.getHospital().trim());
        }
        // 大厅按「就诊时间」筛，因为陪诊员是按住哪天有空来接单的
        applyDateRange(wrapper, CompanionOrder::getVisitTime, query.getStartDate(), query.getEndDate());

        // V3.4：候选集 → 五维打分 → 排序 → 内存分页。
        //
        // 为什么不写进 SQL 的 ORDER BY：① 距离要 Haversine，MySQL 无内置函数；
        // ② 服务能力要按「我在这个科室做过多少单」归一化；
        // ③ 「陪诊员无坐标 → 距离记 0 且不推断」需要一条分支 ——
        //    而 SQL 里写 CASE 会让「没数据」与「坐标相同（距离 0）」落进同一个值。
        List<CompanionOrder> candidates = orderMapper.selectList(wrapper);
        int limit = matchingProperties.getHallCandidateLimit();
        // total 必须是「满足大厅筛选条件的待接单订单数」（ADR-0016 §八），
        // 所以**先记下截断前的真实条数**，再截断候选集。
        int trueTotal = candidates.size();
        if (candidates.size() > limit) {
            log.warn("大厅候选集超过上限，已按就诊时间截断 | companionId={} | 候选={} | 上限={}",
                    me.userId(), candidates.size(), limit);
            candidates = new ArrayList<>(candidates.subList(0, limit));
        }

        sortByMatch(candidates, profile, sortKey);
        return paginate(candidates, query, true, trueTotal);
    }

    /**
     * 大厅运营配置（ADR-0025 · D8）：目前只有「高额」阈值。
     *
     * <p>取值优先级：{@code sys_dict} 的 {@code OPS_PARAM: hall.high-fee-threshold}
     * → {@code application.yml} 默认值。运营参数服务在纯单测里可能为 {@code null}
     * （与 {@code urgeGate()} 同一回落口径），此时直接用配置默认值。</p>
     */
    @Override
    public HallConfigVO hallConfig() {
        int threshold = operationParamService == null
                ? fulfillmentProperties.getHallHighFeeThreshold()
                : operationParamService.getInt(OperationParam.HALL_HIGH_FEE_THRESHOLD);
        return new HallConfigVO().setHighFeeThreshold(threshold);
    }

    /**
     * 解析大厅排序键：请求不传时取配置项，请求与配置走<b>同一份白名单</b>。
     *
     * <p>不在白名单里一律 {@code 400}，不回落推荐序 —— 静默降级会让陪诊员以为
     * 拿到的是「按距离排」的结果，实际是推荐序，拿错误的前提决定接不接单比
     * 直接报错更糟。配置值同样过白名单：「配置写错」和「参数写错」的后果完全一样，
     * 都是拿不到实现的排序键。</p>
     */
    private String resolveHallSortKey(String requestedSort) {
        String raw = StringUtils.hasText(requestedSort)
                ? requestedSort.trim()
                : StringUtils.hasText(fulfillmentProperties.getHallDefaultSort())
                        ? fulfillmentProperties.getHallDefaultSort().trim()
                        : "";
        String sortKey = raw.toUpperCase(Locale.ROOT);
        if (HALL_SORTS.containsKey(sortKey)) {
            return sortKey;
        }
        // 收益优先单独给一句人话：它不是「还没做」，而是「没有可信的金额口径」
        if ("INCOME".equals(sortKey)) {
            throw new BusinessException(ResultCode.PARAM_ERROR,
                    "不支持的排序维度：INCOME；收益优先需要真实结算金额口径，本版未开放，当前仅支持 "
                            + String.join(" / ", HALL_SORTS.keySet()));
        }
        throw new BusinessException(ResultCode.PARAM_ERROR, "不支持的排序维度："
                + (raw.isEmpty() ? "（空值）" : raw) + "；该维度将在后续版本开放，当前仅支持 "
                + String.join(" / ", HALL_SORTS.keySet()));
    }

    /**
     * 按匹配分排序：主键（匹配分降序）→ 兜底键（就诊时间升序 → ID 升序）。
     *
     * <p>ID 那一级不是冗余：同一匹配分、同一就诊时间下若没有它，
     * 同一批数据在两页之间可能重排，分页就不重不漏了。</p>
     */
    private void sortByMatch(List<CompanionOrder> candidates, CompanionProfile profile, String sortKey) {
        if (candidates.size() <= 1) {
            return;
        }
        Map<Long, OrderMatchRank> rankBy = new HashMap<>();
        for (OrderMatchRank rank : matchingService.scoreOrders(profile, candidates)) {
            rankBy.put(rank.orderId(), rank);
        }
        String dimension = HALL_SORTS.getOrDefault(sortKey, SORT_TOTAL);
        Comparator<CompanionOrder> comparator = Comparator
                .comparingDouble((CompanionOrder order) -> -matchScore(rankBy, order, dimension))
                .thenComparing(CompanionOrder::getVisitTime, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(CompanionOrder::getId, Comparator.nullsLast(Comparator.naturalOrder()));
        candidates.sort(comparator);
    }

    /** 取某个订单在指定排序维度上的得分 */
    private static double matchScore(Map<Long, OrderMatchRank> rankBy, CompanionOrder order, String dimension) {
        OrderMatchRank rank = rankBy.get(order.getId());
        if (rank == null) {
            return 0D;
        }
        return SORT_TOTAL.equals(dimension) ? rank.total() : rank.dimension(dimension);
    }

    /**
     * 内存分页（V3.4 大厅）。
     *
     * <p>响应结构与 DB 分页<b>完全一致</b>：{@code total} 仍是「满足大厅筛选条件的
     * 待接单订单数」，{@code pages} 仍是 {@code ceil(total / size)}。
     * 变的只有「哪几条排在前面」。</p>
     *
     * <p>{@code trueTotal} 是<b>截断前</b>的候选数：候选集可能撞上
     * {@code nianglin.matching.hall-candidate-limit} 被截断，但 {@code total}
     * 仍要如实报告筛选条件下的真实条数（ADR-0016 §八「total 语义零变更」）。
     * 切片边界则按<b>实际可用</b>的记录数算 —— 否则 total 大于候选集时会越界。</p>
     */
    private PageResult<OrderVO> paginate(List<CompanionOrder> all, PageQuery<?> query,
                                         boolean withAddress, long trueTotal) {
        long pageNo = query.normalizedPage();
        long size = query.normalizedSize();
        long total = trueTotal;
        long pages = (total + size - 1) / size;
        long available = all.size();
        long from = Math.min(Math.max(0L, (pageNo - 1) * size), available);
        long to = Math.min(from + size, available);
        List<CompanionOrder> records = from >= to ? List.of() : all.subList((int) from, (int) to);
        return new PageResult<>(total, pageNo, size, pages, toVoList(records, withAddress));
    }

    /* ================================================================== */
    /* 4. 订单详情                                                         */
    /* ================================================================== */

    @Override
    public OrderVO detail(Long orderId) {
        CompanionOrder order = requireInvolved(orderId);
        ElderProfile elder = loadElders(List.of(order.getElderId())).get(order.getElderId());
        String companionName = order.getCompanionId() == null
                ? null : loadCompanionNames(List.of(order.getCompanionId())).get(order.getCompanionId());
        return OrderVO.ofDetail(order,
                elder == null ? null : elder.getName(),
                elder == null ? null : ageOf(elder),
                companionName,
                readPhotoList(order.getServicePhotos()))
                .applyUrgeGate(order, urgeGate());
    }

    /* ================================================================== */
    /* 4b. 履约详情（V3.1）                                                */
    /* ================================================================== */

    @Override
    public OrderFulfillmentVO fulfillmentDetail(Long orderId) {
        // 鉴权完全复用 detail 的参与方判定 —— 不为履约另开一套可见性规则
        CompanionOrder order = requireInvolved(orderId);
        return fulfillmentService.fulfillmentDetail(order);
    }

    /* ================================================================== */
    /* 5. 取消订单                                                         */
    /* ================================================================== */

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancel(Long orderId, OrderCancelDTO dto) {
        LoginUser me = SecurityUtils.currentUser();

        CompanionOrder order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BusinessException(ResultCode.ORDER_NOT_FOUND);
        }
        if (!me.userId().equals(order.getFamilyId())) {
            throw new BusinessException(ResultCode.ORDER_NO_PERMISSION);
        }
        OrderStatus from = OrderStatus.of(order.getStatus());

        LocalDateTime now = LocalDateTime.now();
        order.setCancelTime(now);
        order.setCancelReason(dto.getReason().trim());
        order.setCancelBy(me.userId());
        // 状态流转统一走 OrderTransitionService（ADR-0010）：
        // 合法流转判定 / 乐观锁 / 流转日志双写都在入口内完成。
        orderTransitionService.transition(order, OrderStatus.CANCELLED,
                OrderTransitionService.Operator.of(me.userId(), me.role(), false),
                dto.getReason().trim());

        // 取消不清理下游：见 ADR-0023。
        //
        // 打卡、轨迹、聊天、附件、站内信一律保留 —— 取消常常是纠纷的结果或起点，
        // 删掉过程数据等于让管理员在没有证据的情况下仲裁；
        // 陪诊员已经到院打卡的记录是他的劳动凭证，家属取消也不该抹掉。
        // 将来若真要删，必须走独立的数据生命周期策略（归档），不能混进取消逻辑。

        // 这里刻意不发 ORDER_CANCELLED：能走到这一行说明订单还是 PENDING，
        // 也就是还没有陪诊员，收件人为 null。给「还不存在的接单人」发取消通知
        // 是纯粹的死代码。已接单后的取消只能走 M9 纠纷处理，
        // 那条路径由 AdminServiceImpl 向家属与陪诊员双发。
        log.info("订单已取消 | orderId={} | familyId={}", orderId, me.userId());
    }

    /* ================================================================== */
    /* 6. 接单（乐观锁防超卖 —— M4 最重要的验收点）                          */
    /* ================================================================== */

    @Override
    @Transactional(rollbackFor = Exception.class)
    public OrderAcceptResultVO accept(Long orderId) {
        LoginUser me = SecurityUtils.currentUser();
        CompanionProfile profile = requireApprovedCompanion(me.userId());
        // 收口 B · P0-2：抢单与进大厅同一判定入口。
        // 放在查单之前 —— 休息中的人看到 3001（订单不存在）会以为单没了，
        // 真相是他自己关了接单；先报 2013 才指向可操作的动作。
        String rawStatus = profile.getWorkStatus();
        WorkStatus workStatus = WorkStatus.of(rawStatus);
        // 与 hall 同一口径：库里 NOT NULL DEFAULT 'AVAILABLE'，null 按缺省可接单处理
        if (rawStatus != null && (workStatus == null || !workStatus.isAccepting())) {
            throw new BusinessException(ResultCode.COMPANION_NOT_ACCEPTING,
                    "当前处于" + WorkStatus.labelOf(rawStatus)
                            + "，不能抢单；切回「可接单」即可恢复");
        }

        CompanionOrder order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BusinessException(ResultCode.ORDER_NOT_FOUND);
        }
        // 收口 A · P0-1：接单必须校验「无既有指派」。
        // 管理员已把这单指派给别人时，其他陪诊员不能抢 —— 否则改派随时可能
        // 被一个不知情的抢单推翻，管理员与家属都会以为「平台已安排好的人」仍然成立。
        // 指派给本人（companion_id == 我）放行：被指派人正是从这里接单的。
        if (order.getCompanionId() != null && !order.getCompanionId().equals(me.userId())) {
            throw new BusinessException(ResultCode.ORDER_ALREADY_TAKEN,
                    "该订单已被管理员指派给其他陪诊员");
        }
        LocalDateTime now = LocalDateTime.now();
        order.setCompanionId(me.userId());
        order.setAcceptTime(now);

        // 状态流转统一走 OrderTransitionService（ADR-0010）。
        // 乐观锁在这里落地：updateById 带着 @Version，MyBatis-Plus 生成
        //   UPDATE companion_order SET ..., version = version + 1
        //   WHERE id = ? AND version = ?
        // 50 个并发请求里只有第 1 个 affectedRows = 1，其余全是 0 → 3003。
        // 这就是验收项「50 并发同时接同一订单，只有 1 条成功、version 仅 +1」的实现。
        orderTransitionService.transition(order, OrderStatus.ACCEPTED,
                OrderTransitionService.Operator.of(me.userId(), me.role(), false), "已接单");

        notifyOrderAccepted(order, profile);
        log.info("接单成功 | orderId={} | companionId={} | version={}", orderId, me.userId(), order.getVersion());
        return OrderAcceptResultVO.of(order, now);
    }

    /* ================================================================== */
    /* 7. 拒单（不改变订单状态）                                            */
    /* ================================================================== */

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void reject(Long orderId, OrderRejectDTO dto) {
        LoginUser me = SecurityUtils.currentUser();
        requireApprovedCompanion(me.userId());

        CompanionOrder order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BusinessException(ResultCode.ORDER_NOT_FOUND);
        }
        if (OrderStatus.of(order.getStatus()) != OrderStatus.PENDING) {
            // 拒单只对还没被人接走的单子有意义
            throw new BusinessException(ResultCode.ORDER_STATUS_ILLEGAL);
        }

        Long exists = rejectLogMapper.selectCount(Wrappers.<OrderRejectLog>lambdaQuery()
                .eq(OrderRejectLog::getOrderId, orderId)
                .eq(OrderRejectLog::getCompanionId, me.userId()));
        if (exists != null && exists > 0) {
            // 表上有唯一索引 uk_order_companion，这里先查一次是为了给出人话提示，
            // 而不是让用户看到一个数据库约束异常
            throw new BusinessException(ResultCode.CONFLICT, "您已经拒过该订单了");
        }

        OrderRejectLog rejectRow = new OrderRejectLog();
        rejectRow.setOrderId(orderId);
        rejectRow.setCompanionId(me.userId());
        rejectRow.setReason(dto.getReason().trim());
        rejectRow.setRejectTime(LocalDateTime.now());
        rejectLogMapper.insert(rejectRow);

        // P0-1：拒单后清空接单人。
        // 旧语义下拒单不清 companion_id，于是「被指派的人拒了单」之后这张单既不能改派
        // （改派前置是「接单人为空」），又仍挂在他名下 —— 管理员只剩打电话协调，
        // 陪诊员则被一张自己已拒的单无限期占用。
        //
        // 用**条件更新**而不是先查后写：条件是「这单现在仍指派给我且仍是待接单」。
        // 条件不满足（已被别人接走 / 已被改派给别人）就不影响订单，但仍写拒单日志 ——
        // 拒单这件事确实发生过，记录不能丢。
        int released = orderMapper.update(null, Wrappers.<CompanionOrder>lambdaUpdate()
                .setSql("companion_id = NULL")
                .setSql("version = version + 1")
                .eq(CompanionOrder::getId, orderId)
                .eq(CompanionOrder::getCompanionId, me.userId())
                .eq(CompanionOrder::getStatus, OrderStatus.PENDING.name()));
        if (released == 0) {
            log.info("拒单时订单已不再指派给当前陪诊员，接单人未清空 | orderId={} | companionId={}",
                    orderId, me.userId());
        }

        // 刻意不写 order_status_log：拒单没有改变订单状态，
        // 往状态日志里塞一条"状态没变"的记录会把时间线搞乱
        log.info("陪诊员拒单 | orderId={} | companionId={}", orderId, me.userId());
    }

    /* ================================================================== */
    /* 8. 开始服务                                                         */
    /* ================================================================== */

    @Override
    @Transactional(rollbackFor = Exception.class)
    public OrderFlowResultVO start(Long orderId) {
        LoginUser me = SecurityUtils.currentUser();
        requireApprovedCompanion(me.userId());

        CompanionOrder order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BusinessException(ResultCode.ORDER_NOT_FOUND);
        }

        // 先状态后身份，理由见类注释第 1 条：待接单的订单没有陪诊员，
        // 先判归属会回 4003「你不是本单陪诊员」，而 3002 才是用户该知道的。
        // 预检与落库共用同一份判定，不会出现两套状态规则。
        orderTransitionService.requireTransitionAllowed(OrderStatus.of(order.getStatus()),
                OrderStatus.IN_SERVICE,
                OrderTransitionService.Operator.of(me.userId(), me.role(), false));
        if (!me.userId().equals(order.getCompanionId())) {
            throw new BusinessException(ResultCode.NOT_ORDER_COMPANION);
        }

        LocalDateTime now = LocalDateTime.now();
        order.setStartTime(now);
        orderTransitionService.transition(order, OrderStatus.IN_SERVICE,
                OrderTransitionService.Operator.of(me.userId(), me.role(), false), "已开始服务");

        return OrderFlowResultVO.ofStarted(now);
    }

    /* ================================================================== */
    /* 9. 完成服务                                                         */
    /* ================================================================== */

    @Override
    @Transactional(rollbackFor = Exception.class)
    public OrderFlowResultVO complete(Long orderId, OrderCompleteDTO dto) {
        LoginUser me = SecurityUtils.currentUser();
        requireApprovedCompanion(me.userId());

        CompanionOrder order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BusinessException(ResultCode.ORDER_NOT_FOUND);
        }

        // 同样先判状态后判归属，与 start 保持一致的错误码优先级
        orderTransitionService.requireTransitionAllowed(OrderStatus.of(order.getStatus()),
                OrderStatus.COMPLETED,
                OrderTransitionService.Operator.of(me.userId(), me.role(), false));
        if (!me.userId().equals(order.getCompanionId())) {
            throw new BusinessException(ResultCode.NOT_ORDER_COMPANION);
        }

        String summary = clearable(dto.getSummary());
        if (summary != null) {
            String hit = ComplianceCheckUtil.firstHit(summary);
            if (hit != null) {
                // 合规红线：命中"诊断 / 处方 / 用药建议"类表述直接拒绝入库，
                // 并把命中的词回给用户，让他知道改哪里
                throw new BusinessException(ResultCode.ORDER_SUMMARY_ILLEGAL,
                        "服务小结不能包含「" + hit + "」这类诊断或用药建议，请改为记录过程");
            }
        }
        String photosJson = writePhotoList(dto.getPhotos());

        // P0-3：完成服务前必须留下「到院」或「完成」打卡的凭证。
        // 位置在状态预检、身份校验与合规校验之后、状态写入之前：
        // · 放在状态校验之后 —— 否则一张 PENDING 单会先报 3012 而不是 3002，把用户引向错误方向；
        // · 放在身份校验之后 —— 他人调用仍然回 4003，不会泄露这张单的留痕情况；
        // · 放在合规校验之后 —— 小结含用药建议时仍然先回 3007，提示要能一次改对。
        requireCheckinProof(order);

        LocalDateTime now = LocalDateTime.now();
        order.setFinishTime(now);
        if (summary != null) {
            order.setServiceSummary(summary);
        }
        if (photosJson != null) {
            order.setServicePhotos(photosJson);
        }
        orderTransitionService.transition(order, OrderStatus.COMPLETED,
                OrderTransitionService.Operator.of(me.userId(), me.role(), false), "服务已完成");

        // ADR-0009：完成时随状态变更同事务生成服务费明细并重算 actual_fee
        orderFeeItemService.applyOnComplete(orderId, dto.getFee());

        notifyOrderCompleted(order);

        // 结算状态读库里的真实值返回，不写死 UNPAID ——
        // 一期虽然恒为 UNPAID，但 M9 支持线下回填之后写死就是一句谎话
        log.info("订单已完成 | orderId={} | companionId={} | declaredFee={}", orderId, me.userId(), dto.getFee());
        return OrderFlowResultVO.ofCompleted(now, order.getPaymentStatus());
    }

    /**
     * 完成服务的留痕校验（closure-2026-11 · P0-3）。
     *
     * <p><b>为什么必须有打卡才能结束订单</b>：陪诊员接单后可以直接「完成服务」把订单结束，
     * 一个打卡都不做 —— 订单变成「已完成」，家属能去评价，而打卡表、轨迹表、服务照片全是空的。
     * 更要紧的是订单一旦完成就<b>再也补不了打卡</b>（打卡要求订单处于已接单或服务中），
     * 事后要证明「确实到院了、确实取药了」，系统里没有任何证据。</p>
     *
     * <p><b>要哪些节点由订单所属 SKU 的 {@code required_nodes} 决定（ADR-0025）</b>：
     * 全程陪诊要 6 个、半程/短时跳过「取药」、代办类只要「出发/到院/完成」。
     * 一期把 {@code ARRIVE + FINISH} 写死在这里，对代办单是不成立的 ——
     * 代取报告不存在「就诊中」，更不存在「取药」。</p>
     *
     * <p>{@code required_nodes} 是<b>必须集，不是白名单</b>：不在集里的节点仍然可以打，
     * 只是不打卡也能完结订单。校验只判「必需的那几个是否都存在」。</p>
     *
     * <p><b>不选「自动补一条 FINISH 打卡」</b>：自动补录等于让「系统替陪诊员声称他完成了服务」，
     * 与「留痕 = 陪诊员真实动作」的语义冲突。宁可拒绝，也不伪造证据。</p>
     *
     * <p>开关 {@code nianglin.execution.require-checkin-on-complete} 默认开，
     * 仅用于历史数据回填与极端场景快速降级。</p>
     */
    private void requireCheckinProof(CompanionOrder order) {
        if (Boolean.FALSE.equals(requireCheckinOnComplete)) {
            return;
        }
        List<CheckinNode> required = requiredNodesOf(order);
        if (required.isEmpty()) {
            // 兜底：与一期口径一致（到院 + 完成）。走到这里说明 SKU 行缺失或配置被写坏，
            // 宁可回到最严的老规则，也不能因为「读不到配置」变成「什么卡都不用打」。
            required = List.of(CheckinNode.ARRIVE, CheckinNode.FINISH);
            log.warn("订单所属 SKU 未配必填节点，回落到 到院+完成 | orderId={} | serviceType={}",
                    order.getId(), order.getServiceType());
        }
        List<String> names = required.stream().map(CheckinNode::name).toList();
        List<OrderCheckin> rows = orderCheckinMapper.selectList(Wrappers.<OrderCheckin>lambdaQuery()
                .eq(OrderCheckin::getOrderId, order.getId())
                .in(OrderCheckin::getNode, names));
        Set<String> finished = rows == null ? Set.of()
                : rows.stream().map(OrderCheckin::getNode).collect(Collectors.toSet());
        List<String> missing = required.stream()
                .filter(node -> !finished.contains(node.name()))
                .map(CheckinNode::getLabel)
                .toList();
        if (!missing.isEmpty()) {
            // 动态文案：默认 message 只能是通用句，缺的是哪几个节点必须当场说清楚
            throw new BusinessException(ResultCode.ORDER_CHECKIN_REQUIRED,
                    "请先完成「" + String.join("、", missing) + "」打卡再结束服务");
        }
    }

    /**
     * 订单所属 SKU 的必填打卡节点（ADR-0025）。
     *
     * <p>只认订单上的 {@code service_sku_id}；读不到（历史数据 / SKU 被删）
     * 或解析失败时返回空列表，由调用方决定回落到最严的「到院 + 完成」。
     * 解析失败<b>不抛异常</b>：完结订单的主路径不应该因为一行配置脏了就 500，
     * 但也不能默默放行 —— 所以回落 + WARN，行为可见且可排查。</p>
     */
    private List<CheckinNode> requiredNodesOf(CompanionOrder order) {
        if (order.getServiceSkuId() == null) {
            return List.of();
        }
        ServiceSku sku = serviceSkuMapper.selectById(order.getServiceSkuId());
        if (sku == null || sku.getRequiredNodes() == null || sku.getRequiredNodes().isBlank()) {
            return List.of();
        }
        List<CheckinNode> nodes = new ArrayList<>();
        for (String part : sku.getRequiredNodes().split(",")) {
            String value = part.trim();
            if (value.isEmpty()) {
                continue;
            }
            CheckinNode node = CheckinNode.of(value);
            if (node == null) {
                log.warn("SKU 必填节点配置含非法值，已忽略 | skuCode={} | node={}",
                        sku.getSkuCode(), value);
                continue;
            }
            nodes.add(node);
        }
        return nodes;
    }

    /* ================================================================== */
    /* 10. 时间线                                                          */
    /* ================================================================== */

    @Override
    public List<OrderTimelineVO> timeline(Long orderId) {
        requireInvolved(orderId);
        List<OrderStatusLog> rows = statusLogMapper.selectList(Wrappers.<OrderStatusLog>lambdaQuery()
                .eq(OrderStatusLog::getOrderId, orderId)
                .orderByAsc(OrderStatusLog::getOperateTime)
                .orderByAsc(OrderStatusLog::getId));
        return rows.stream().map(OrderTimelineVO::of).toList();
    }

    /* ================================================================== */
    /* 11. 评价推进（供 M7 调用）                                           */
    /* ================================================================== */

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void markReviewed(Long orderId) {
        CompanionOrder order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BusinessException(ResultCode.ORDER_NOT_FOUND);
        }
        if (OrderStatus.REVIEWED.name().equals(order.getStatus())) {
            // 幂等：评价接口在并发重试下可能调用两次，第二次不该报错
            return;
        }

        LoginUser me = SecurityUtils.currentUser();
        // 状态流转交给 OrderTransitionService 判定（ADR-0010）：
        // 「评价接口传了未完成的订单」会被转移表拦成 3002，
        // 而不是在这里另写一份状态校验（收口前这里是第 5 份重复判定）。
        try {
            orderTransitionService.transition(order, OrderStatus.REVIEWED,
                    OrderTransitionService.Operator.of(me.userId(), me.role(), false), "家属提交评价");
        } catch (BusinessException e) {
            // 并发下另一个请求已经推进过了，日志也已由它写入，这里直接返回
            if (OrderStatus.REVIEWED.name().equals(order.getStatus())) {
                log.info("订单状态已被其他请求推进到已评价，跳过 | orderId={}", orderId);
                return;
            }
            throw e;
        }
        log.info("订单状态已推进 | orderId={} | {} → {}", orderId,
                OrderStatus.COMPLETED.name(), OrderStatus.REVIEWED.name());
    }

    /* ================================================================== */
    /* 12. 管理员强制终态（供 M9 纠纷处理调用）                             */
    /* ================================================================== */

    @Override
    @Transactional(rollbackFor = Exception.class)
    public CompanionOrder forceTerminal(Long orderId, OrderStatus target, String remark) {
        if (target == null || !target.isAdminForceable()) {
            // 只允许 COMPLETED / CANCELLED。允许改成 IN_SERVICE 之类的话，
            // 状态机会被拉回中间态，而双方对「谁该继续做」没有任何共识
            throw new BusinessException(ResultCode.PARAM_ERROR, "只能强制进入「已完成」或「已取消」状态");
        }

        CompanionOrder order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BusinessException(ResultCode.ORDER_NOT_FOUND);
        }
        OrderStatus current = OrderStatus.of(order.getStatus());

        LocalDateTime now = LocalDateTime.now();
        if (target == OrderStatus.CANCELLED) {
            order.setCancelTime(now);
            order.setCancelReason(remark);
        }
        if (target == OrderStatus.COMPLETED) {
            order.setFinishTime(now);
        }
        // 管理员强制终态是状态机的**明确豁免路径**：判定由 isAdminForceable / isTerminal
        // 承担，不经 TRANSITIONS（ADR-0010 明确要求），但流转日志仍然双写。
        orderTransitionService.forceTerminal(order, target,
                SecurityUtils.currentUser().userId(), "管理员强制变更：" + remark);

        // P0-6：强制完成与正常完成走同一套费用汇总。
        // 正常完成会调 applyOnComplete 把申报服务费落成费用明细并重算 actual_fee，
        // 而强制完成原本什么都不算 —— 结算金额取 COALESCE(actual_fee, fee)，
        // 于是陪诊员先垫的挂号费、药费不进结算，系统一声不响，陪诊员少收钱。
        // 传 null 而不是 0：applyOnComplete 在 declaredFee == null 时不插入服务费明细，
        // 只重算已存在明细的合计 —— 管理员强制完成时陪诊员可能压根没申报服务费，
        // 系统不该凭空造一条 0 元明细。
        // 调用位置在状态写入之后（与正常完成一致），同一事务内。
        if (target == OrderStatus.COMPLETED) {
            orderFeeItemService.applyOnComplete(orderId, null);
        }

        log.info("管理员强制变更订单终态 | orderId={} | {} → {} | operator={}",
                orderId, current == null ? null : current.name(), target.name(),
                SecurityUtils.currentUser().userId());
        return orderMapper.selectById(orderId);
    }

    /* ================================================================== */
    /* 归属校验（跨模块复用）                                               */
    /* ================================================================== */

    @Override
    public CompanionOrder requireInvolved(Long orderId) {
        return requireInvolved(orderId, SecurityUtils.currentUser());
    }

    @Override
    public CompanionOrder requireInvolved(Long orderId, LoginUser me) {
        CompanionOrder order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new BusinessException(ResultCode.ORDER_NOT_FOUND);
        }
        if (me == null) {
            throw new BusinessException(ResultCode.UNAUTHORIZED);
        }
        if (me.isAdmin()) {
            return order;
        }
        if (me.userId().equals(order.getFamilyId())) {
            return order;
        }
        if (order.getCompanionId() != null && me.userId().equals(order.getCompanionId())) {
            return order;
        }
        if (RoleConstants.ELDER.equals(me.role()) && isOrderElder(order, me.userId())) {
            return order;
        }
        throw new BusinessException(ResultCode.ORDER_NO_PERMISSION);
    }

    /* ================================================================== */
    /* 候选陪诊员推荐（V3.4）                                              */
    /* ================================================================== */

    @Override
    public OrderRecommendVO recommendCompanions(Long orderId, Integer limit) {
        CompanionOrder order = requireInvolved(orderId);
        // 归属校验：即使角色对了，也必须是「这一单的下单家属」。
        // requireInvolved 放行的是「相关方」（家属 / 陪诊员 / 老人 / 管理员），
        // 而候选名单只有下单家属能看 —— 否则接单方能看到还有谁在候选里。
        if (!Objects.equals(order.getFamilyId(), SecurityUtils.currentUserId())) {
            throw new BusinessException(ResultCode.ORDER_NO_PERMISSION,
                    "只有下单家属可以查看该订单的候选陪诊员");
        }
        return matchingService.recommendCompanions(order, normalizeRecommendLimit(limit));
    }

    /**
     * 推荐条数归一化：默认取配置 {@code nianglin.matching.recommend-limit}，
     * 上限取 {@code nianglin.matching.recommend-max-limit}。
     *
     * <p>非法值（{@code null} / 小于 1）一律落到默认值，**不报错** ——
     * 这是个只读端点，为一个「返回几条」把请求打回去没有意义。
     * 默认值本身也要夹到上限内：配置写反了（默认 30 / 上限 20）时取 20。</p>
     */
    private int normalizeRecommendLimit(Integer limit) {
        int max = matchingProperties.getRecommendMaxLimit();
        if (limit == null || limit < 1) {
            return Math.min(matchingProperties.getRecommendLimit(), max);
        }
        return Math.min(limit, max);
    }

    /* ================================================================== */
    /* 内部工具：订单事件站内信（M8）                                        */
    /* ================================================================== */

    /*
     * 为什么订单模块要直接调 MessageService，而不是等 M8 来「订阅」：
     * 订单状态机是唯一的真源，只有它知道「这一秒谁变成了接单人」。
     * 把这件事推给一个旁路监听器，就得在库里比状态快照 —— 那是更贵也更不准的做法。
     *
     * 三条约定（与 M6 漏服提醒保持一致）：
     *   1. 文案不自拼，全部交给 MessageTemplateUtil；
     *   2. 姓名类占位符由调用方先脱敏，MessageService 不知道哪个字段是隐私；
     *   3. 不 try/catch 吞异常 —— 这些方法本身处在 @Transactional 里，
     *      吞掉一个来自「已加入当前事务」的异常会让外层提交时抛
     *      UnexpectedRollbackException，比直接失败更难查。
     *      推送环节自身的失败已经在 MessageServiceImpl.pushNewMessage 内部处理掉了。
     */

    /** 就诊时间在站内信里的展示格式：不带年份，通知里只看「几号几点」 */
    private static final DateTimeFormatter NOTIFY_TIME_FORMAT = DateTimeFormatter.ofPattern("MM-dd HH:mm");

    /**
     * 下单成功 → 广播给「全部已审核陪诊员」。
     *
     * <p>大厅是「谁先看到谁抢」的模型，所以这条通知必须群发：
     * 只发给某一个人等于把订单私下指派给他，大厅也就形同虚设了。</p>
     */
    private void notifyOrderCreated(CompanionOrder order) {
        List<Long> receivers = approvedCompanionUserIds();
        if (receivers.isEmpty()) {
            // 一个已审核陪诊员都没有是正常的（新环境，或全被驳回），
            // 但不能因此让家属下不了单 —— 订单照样进大厅，等有人过审后自然能看到
            log.info("下单通知无接收人（当前没有已审核陪诊员） | orderId={}", order.getId());
            return;
        }
        Map<String, Object> params = new HashMap<>(4);
        params.put("orderNo", order.getOrderNo());
        params.put("visitTime", order.getVisitTime() == null ? null
                : order.getVisitTime().format(NOTIFY_TIME_FORMAT));
        params.put("hospital", order.getHospital());
        messageService.sendBatch(receivers, MessageType.ORDER_CREATED, order.getId(), params);
    }

    /** 接单成功 → 通知下单家属「谁来了」 */
    private void notifyOrderAccepted(CompanionOrder order, CompanionProfile companion) {
        Map<String, Object> params = new HashMap<>(2);
        params.put("companionName", MaskUtil.name(companion == null ? null : companion.getRealName()));
        params.put("orderNo", order.getOrderNo());
        messageService.send(order.getFamilyId(), MessageType.ORDER_ACCEPTED, order.getId(), params);
    }

    /** 服务完成 → 通知下单家属去评价 */
    private void notifyOrderCompleted(CompanionOrder order) {
        Map<String, Object> params = new HashMap<>(2);
        params.put("orderNo", order.getOrderNo());
        messageService.send(order.getFamilyId(), MessageType.ORDER_COMPLETED, order.getId(), params);
    }

    /**
     * 全部「已审核」陪诊员的用户 ID。
     *
     * <p>用 {@code userId} 而不是 {@code companion_profile.id}：前者是登录身份，
     * 后者只是快照行号，两者在库里并不相等（M3 实测已确认）。
     * 一人多行快照时 {@code distinct()} 保证只发一条。</p>
     */
    private List<Long> approvedCompanionUserIds() {
        return companionProfileMapper.selectList(Wrappers.<CompanionProfile>lambdaQuery()
                        .eq(CompanionProfile::getAuditStatus, AuditStatus.APPROVED.name())
                        // 收口 B · P0-2：只广播给真正在接单的人。
                        // 推给休息中 / 离线的人，他接不了单又被打扰，只会更快关掉开关。
                        // 与 FulfillmentServiceImpl#notifyAvailableCompanions 同一口径。
                        .eq(CompanionProfile::getWorkStatus, WorkStatus.AVAILABLE.name())
                        // 只取需要的一列，避免把整行（含证件号快照）读进内存
                        .select(CompanionProfile::getUserId))
                .stream()
                .map(CompanionProfile::getUserId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
    }

    /* ================================================================== */
    /* 内部工具：校验                                                       */
    /* ================================================================== */

    /**
     * 陪诊员资质校验（大厅 / 接单 / 拒单 / 开始 / 完成都要过）。
     *
     * <p>角色是 {@code COMPANION} 只说明「这个账号被定义成陪诊员」，
     * 不说明「他的资质已经审过了」。未审核或无快照一律 {@code 2003}；
     * 审过但健康证已过期一律 {@code 2011}（到期日为空的存量档案放行，V5 · C1）。</p>
     */
    private CompanionProfile requireApprovedCompanion(Long userId) {
        CompanionProfile profile = findCompanionProfile(userId);
        AuditStatus status = profile == null ? null : AuditStatus.of(profile.getAuditStatus());
        if (status == null || !status.isApproved()) {
            throw new BusinessException(ResultCode.COMPANION_NOT_AUDITED);
        }
        // 「审过了」不等于「证还有效」：只拦明确过期的，到期日为空的存量档案
        // 放行（尚未补录，见 V5 · C1）。与 2003 同一入口，五个调用点一次性生效
        LocalDate certExpire = profile.getHealthCertExpire();
        if (certExpire != null && certExpire.isBefore(LocalDate.now())) {
            throw new BusinessException(ResultCode.HEALTH_CERT_EXPIRED);
        }
        return profile;
    }

    /** 当前用户是否为该订单的就诊老人本人 */
    private boolean isOrderElder(CompanionOrder order, Long userId) {
        ElderProfile elder = loadElders(List.of(order.getElderId())).get(order.getElderId());
        return elder != null && elder.getUserId() != null && elder.getUserId().equals(userId);
    }

    /* ================================================================== */
    /* 内部工具：查询装配                                                   */
    /* ================================================================== */

    /**
     * 实体分页 → VO 分页。
     *
     * @param withAddress 是否返回地址（大厅需要，我的订单不需要）
     */
    private PageResult<OrderVO> toVoPage(Page<CompanionOrder> page, boolean withAddress) {
        List<CompanionOrder> records = page.getRecords();
        if (records.isEmpty()) {
            return new PageResult<>(page.getTotal(), page.getCurrent(), page.getSize(), page.getPages(), List.of());
        }
        return new PageResult<>(page.getTotal(), page.getCurrent(), page.getSize(), page.getPages(),
                toVoList(records, withAddress));
    }

    /**
     * 实体列表 → VO 列表（批量补老人姓名与陪诊员姓名，避免 N+1）。
     *
     * @param withAddress 是否返回地址（大厅需要，我的订单不需要）
     */
    private List<OrderVO> toVoList(List<CompanionOrder> records, boolean withAddress) {
        if (records.isEmpty()) {
            return List.of();
        }

        Map<Long, ElderProfile> elders = loadElders(records.stream()
                .map(CompanionOrder::getElderId)
                .filter(Objects::nonNull)
                .distinct()
                .toList());
        Map<Long, String> companionNames = loadCompanionNames(records.stream()
                .map(CompanionOrder::getCompanionId)
                .filter(Objects::nonNull)
                .distinct()
                .toList());

        List<OrderVO> list = records.stream().map(order -> {
            ElderProfile elder = elders.get(order.getElderId());
            String elderName = elder == null ? null : elder.getName();
            Integer age = elder == null ? null : ageOf(elder);
            String companionName = order.getCompanionId() == null
                    ? null : companionNames.get(order.getCompanionId());
            return (withAddress
                    ? OrderVO.ofHall(order, elderName, age, companionName)
                    : OrderVO.ofList(order, elderName, age, companionName))
                    .applyUrgeGate(order, urgeGate());
        }).toList();

        return list;
    }

    /** 催单门槛：两个阈值都来自 {@code nianglin.fulfillment.urge-*}，装配时读一次即可 */
    private OrderVO.UrgeGate urgeGate() {
        int cooldownMinutes = operationParamService == null
                ? fulfillmentProperties.getUrgeCooldownMinutes()
                : operationParamService.getInt(OperationParam.URGE_COOLDOWN_MINUTES);
        return new OrderVO.UrgeGate(fulfillmentProperties.getUrgeMaxTimes(), cooldownMinutes);
    }

    /**
     * 批量取老人档案（{@code id → 档案}）。
     *
     * <p>走 {@code OrderReadMapper} 而不是 {@code ElderProfileMapper}：
     * 后者带逻辑删除过滤，会让已删除档案的历史订单丢失老人姓名，
     * 而 M3 的删除流程刻意保留了物理行正是为了这些历史订单。</p>
     */
    private Map<Long, ElderProfile> loadElders(Collection<Long> elderIds) {
        if (elderIds == null || elderIds.isEmpty()) {
            return Map.of();
        }
        Map<Long, ElderProfile> map = new HashMap<>();
        for (ElderProfile elder : orderReadMapper.selectEldersIgnoringLogicDelete(elderIds)) {
            map.put(elder.getId(), elder);
        }
        return map;
    }

    /** 批量取陪诊员姓名（{@code userId → 真实姓名}） */
    private Map<Long, String> loadCompanionNames(Collection<Long> companionIds) {
        if (companionIds == null || companionIds.isEmpty()) {
            return Map.of();
        }
        return companionProfileMapper.selectList(Wrappers.<CompanionProfile>lambdaQuery()
                        .in(CompanionProfile::getUserId, companionIds))
                .stream()
                .filter(p -> p.getUserId() != null)
                .collect(Collectors.toMap(CompanionProfile::getUserId,
                        p -> p.getRealName() == null ? "" : p.getRealName(),
                        (a, b) -> a));
    }

    /**
     * 查陪诊员快照行。
     *
     * <p>用 {@code selectList} 取首行而不是 {@code selectOne}：
     * {@code selectOne} 遇到重复行会抛 {@code TooManyResultsException}，
     * 把「数据脏了」升级成「接口 500」。这里只取 id 最小的一行，接口照常可用。</p>
     *
     * <p>{@code LIMIT 1}：既然只要首行，就别把该用户的所有资质行都拉进内存。</p>
     */
    private CompanionProfile findCompanionProfile(Long userId) {
        List<CompanionProfile> list = companionProfileMapper.selectList(Wrappers.<CompanionProfile>lambdaQuery()
                .eq(CompanionProfile::getUserId, userId)
                .orderByAsc(CompanionProfile::getId)
                .last("LIMIT 1"));
        return list.isEmpty() ? null : list.get(0);
    }

    /** 当前老人账号关联的档案 ID（用于 ELDER 的数据范围） */
    private List<Long> myElderProfileIds(Long userId) {
        return elderProfileMapper.selectList(Wrappers.<ElderProfile>lambdaQuery()
                        .eq(ElderProfile::getUserId, userId))
                .stream()
                .map(ElderProfile::getId)
                .toList();
    }

    /** 该陪诊员已经拒过的订单 ID（大厅要排除掉） */
    private List<Long> rejectedOrderIds(Long companionId) {
        return rejectLogMapper.selectList(Wrappers.<OrderRejectLog>lambdaQuery()
                        .eq(OrderRejectLog::getCompanionId, companionId))
                .stream()
                .map(OrderRejectLog::getOrderId)
                .distinct()
                .toList();
    }

    /* ================================================================== */
    /* 内部工具：写入                                                       */
    /* ================================================================== */

    /**
     * 写一条状态流转日志。
     *
     * <p>{@code operatorName} 在这里定格成快照，之后操作人改名不会篡改历史。</p>
     *
     * @param from 变更前状态，首次下单传 {@code null}
     */
    private void writeStatusLog(Long orderId, OrderStatus from, OrderStatus to, LoginUser me, String remark) {
        OrderStatusLog row = new OrderStatusLog();
        row.setOrderId(orderId);
        row.setFromStatus(from == null ? null : from.name());
        row.setToStatus(to.name());
        row.setOperatorId(me == null ? null : me.userId());
        row.setOperatorName(me == null ? null : resolveOperatorName(me));
        row.setOperatorRole(me == null ? RoleConstants.SYSTEM : me.role());
        row.setRemark(remark);
        row.setIsForce(0);
        row.setOperateTime(LocalDateTime.now());
        statusLogMapper.insert(row);
    }

    /** 操作人显示名：陪诊员取资质快照里的真实姓名，其余取昵称，都没有再退到用户名 */
    private String resolveOperatorName(LoginUser me) {
        if (RoleConstants.COMPANION.equals(me.role())) {
            CompanionProfile profile = findCompanionProfile(me.userId());
            if (profile != null && StringUtils.hasText(profile.getRealName())) {
                return profile.getRealName();
            }
        }
        SysUser user = sysUserMapper.selectById(me.userId());
        if (user == null) {
            return me.username();
        }
        if (StringUtils.hasText(user.getRealName())) {
            return user.getRealName();
        }
        if (StringUtils.hasText(user.getNickname())) {
            return user.getNickname();
        }
        return user.getUsername();
    }

    /* ================================================================== */
    /* 内部工具：订单号与费用                                               */
    /* ================================================================== */

    /**
     * 生成订单号 {@code NL + yyyyMMdd + 6 位当日序列}。
     *
     * <p><b>正常路径</b>：用 Redis 的 {@code INCR} 而不是「查当天最大订单号 + 1」——
     * 后者在并发下两个请求会读到同一个最大值，然后一起撞上 {@code uk_order_no}
     * 唯一索引，下单接口在高峰期随机失败，且失败原因对用户完全不可理解。
     * {@code INCR} 是单线程原子的，天然不重复。</p>
     *
     * <p>序列 key 按天分桶并设 2 天 TTL，因此跨零点自动从 1 重新开始，
     * 不需要清理任务。</p>
     *
     * <h3>为什么还要补一次唯一性兜底</h3>
     *
     * <p>{@code INCR} 的「不重复」有一个隐含前提：<b>计数器活得比当天已发出的订单号更久</b>。
     * 这个前提是会被打破的 —— Redis 被清空、未开持久化重启、或 key 的 2 天 TTL 先到期，
     * 而当天已发出的订单号还留在库里。此时计数器从 1 重新开始，直接撞上
     * {@code uk_order_no}，用户看到的是下单接口报「该记录已存在」（409）：
     * 既看不懂，也无法自救 —— 重试多少次都一样，直到计数器自己爬过冲突值。</p>
     *
     * <p>所以每次发号后补一次唯一性判断：命中已存在的号就说明计数器失效了，
     * 把计数器<b>原子地</b>抬到「库里当天已用的最大序号」之后重新发号。
     * 代价是每单多一次走唯一索引的等值查询 —— 换的是「Redis 数据丢了也不会让用户下不了单」，
     * 在下单这种低频写路径上这个交换是划算的。</p>
     */
    private String nextOrderNo() {
        String day = LocalDate.now().format(ORDER_DAY_FORMAT);
        String key = RedisKeyConstants.orderSeq(day);

        for (int attempt = 1; attempt <= ORDER_NO_MAX_ATTEMPTS; attempt++) {
            Long seq;
            if (attempt == 1) {
                seq = redisTemplate.opsForValue().increment(key);
                if (seq != null && seq == 1L) {
                    redisTemplate.expire(key, ORDER_SEQ_TTL);
                }
            } else {
                // 冲突后的重新发号：先抬到库内当天最大值再原子取号
                seq = raiseSeqAbove(key, maxUsedSeq(day));
            }

            if (seq == null) {
                log.error("订单号序列获取失败，Redis 未返回自增值 | key={}", key);
                throw new BusinessException(ResultCode.SYSTEM_ERROR, "订单号生成失败，请稍后重试");
            }

            String orderNo = ORDER_NO_PREFIX + day
                    + String.format("%0" + ORDER_NO_SEQ_WIDTH + "d", seq);
            if (!orderNoExists(orderNo)) {
                return orderNo;
            }

            log.warn("订单号已存在，判定为当日序列计数器失效，将抬升至库内最大序号后重发 | "
                    + "conflict={} | dbMaxSeq={} | attempt={}", orderNo, maxUsedSeq(day), attempt);
        }

        log.error("订单号连续 {} 次生成失败，当日序列异常 | day={}", ORDER_NO_MAX_ATTEMPTS, day);
        throw new BusinessException(ResultCode.SYSTEM_ERROR, "订单号生成失败，请稍后重试");
    }

    /** 订单号是否已存在（走 {@code uk_order_no} 唯一索引的等值查询） */
    private boolean orderNoExists(String orderNo) {
        Long count = orderMapper.selectCount(new LambdaQueryWrapper<CompanionOrder>()
                .eq(CompanionOrder::getOrderNo, orderNo));
        return count != null && count > 0L;
    }

    /**
     * 库里当天已发出的最大序号；当天没有订单时返回 0。
     *
     * <p>订单号长度固定（前缀 + 8 位日期 + 6 位序列），所以直接在 SQL 里
     * 截取序列段取最大值，而不是把当天所有订单号拉回内存自己解析。</p>
     */
    private long maxUsedSeq(String day) {
        QueryWrapper<CompanionOrder> wrapper = new QueryWrapper<>();
        wrapper.select("IFNULL(MAX(CAST(SUBSTRING(`order_no`, " + ORDER_NO_SEQ_START
                        + ") AS UNSIGNED)), 0)")
                .likeRight("order_no", ORDER_NO_PREFIX + day);
        List<Object> values = orderMapper.selectObjs(wrapper);
        if (values == null || values.isEmpty() || values.get(0) == null) {
            return 0L;
        }
        return Long.parseLong(String.valueOf(values.get(0)));
    }

    /**
     * 把当日序列计数器抬到 {@code floor} 之上并原子取下一个号。
     *
     * <p>用 Lua 而不是「先 GET 再 SET」：并发下「自己读到 18、另一个线程已经涨到 25、
     * 自己再写回 18」会把已经发出去的号又发一遍 —— 兜底逻辑自己制造重复。
     * 判断与自增放进一次 Redis 调用才安全；计数器只增不减。</p>
     *
     * @param floor 已用掉的最大序号，返回值为 {@code max(当前值, floor) + 1}
     */
    private Long raiseSeqAbove(String key, long floor) {
        return redisTemplate.execute(RAISE_SEQ_SCRIPT, List.of(key), String.valueOf(floor));
    }

    /**
     * 服务费：传了就用传的（只做两位小数归一），没传就按订单所属 SKU 算。
     *
     * <p>规则（ADR-0025）：{@code fee = sku.basePrice + (夜间或周末 ? sku.offHoursExtra : 0)}。
     * 夜间 = {@code hour >= 18 || hour < 8}，周末 = 周六 / 周日。
     * 公式本体在 {@code ServiceSkuServiceImpl#calcFee}，与报价接口共用 ——
     * 这里<b>不</b>再写一份，否则又会出现「页面显示 88、入库 98」。</p>
     *
     * <p>为什么 {@code given} 分支保留：历史客户端 / 脚本可能带着旧口径的 {@code fee}
     * 调用，直接报错会中断它们的调用链。新代码（含本仓库前端）一律不传。</p>
     */
    private BigDecimal resolveFee(BigDecimal given, ServiceSku sku, LocalDateTime visitTime) {
        if (given != null) {
            if (given.signum() < 0) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "服务费不能为负数");
            }
            return given.setScale(2, RoundingMode.HALF_UP);
        }
        return serviceSkuService.calcFee(sku, visitTime);
    }

    /**
     * 按 SKU 的两个必填开关判定医院 / 科室。
     *
     * <p>ADR-0025：代办类没有科室、{@code DELIVER_DOC} 连医院都没有，所以两个字段从
     * 「DTO 上的 {@code @NotBlank}」改为这里按 SKU 判定。空值返回 {@code null}
     * 而<b>不是空串</b> —— 「没填」与「填了空」在 SQL 里不能合一。
     */
    private static String requireBySku(String value, ServiceSku sku,
                                       boolean hospital, String missingMsg, String reasonMsg) {
        boolean required = hospital
                ? (sku.getRequiresHospital() != null && sku.getRequiresHospital() == 1)
                : (sku.getRequiresDepartment() != null && sku.getRequiresDepartment() == 1);
        String trimmed = value == null ? null : value.trim();
        if (trimmed == null || trimmed.isEmpty()) {
            if (required) {
                throw new BusinessException(ResultCode.PARAM_ERROR, missingMsg);
            }
            return null;
        }
        if (!required) {
            // 不必填却传了：保留（代办单也可能确实知道是哪个医院、哪个科）
            log.debug("SKU 不要求该字段但客户端传了，按原值落库 | sku={} | value={}",
                    sku.getSkuCode(), trimmed);
        }
        return trimmed.isEmpty() ? null : trimmed;
    }

    /* ================================================================== */
    /* 内部工具：查询条件                                                   */
    /* ================================================================== */

    /**
     * 解析多值状态参数。
     *
     * <p>非法取值直接 {@code 400} 而不是忽略：前端传了 {@code status=PENDNG}（拼错）
     * 却拿到全量列表，会以为筛选生效了，然后拿这份数据做出错误的产品判断。</p>
     */
    private static List<String> parseStatuses(String raw) {
        if (!StringUtils.hasText(raw)) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (String part : raw.split(",")) {
            String value = part.trim();
            if (value.isEmpty()) {
                continue;
            }
            OrderStatus status = OrderStatus.of(value);
            if (status == null) {
                throw new BusinessException(ResultCode.PARAM_ERROR, "订单状态取值不合法：" + value);
            }
            if (!result.contains(status.name())) {
                result.add(status.name());
            }
        }
        return result;
    }

    /**
     * 日期区间筛选（闭区间）。
     *
     * <p>结束日期用 {@code < 次日 0 点} 而不是 {@code <= 当日 23:59:59}：
     * {@code DATETIME} 没有小数秒时后者看起来没问题，一旦将来改成
     * {@code DATETIME(3)}，{@code 23:59:59.500} 就会被漏掉。</p>
     */
    private void applyDateRange(LambdaQueryWrapper<CompanionOrder> wrapper,
                                SFunction<CompanionOrder, ?> column,
                                String startDate, String endDate) {
        LocalDate start = parseDate(startDate, "startDate");
        LocalDate end = parseDate(endDate, "endDate");
        if (start != null && end != null && start.isAfter(end)) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "开始日期不能晚于结束日期");
        }
        if (start != null) {
            wrapper.ge(column, start.atStartOfDay());
        }
        if (end != null) {
            wrapper.lt(column, end.plusDays(1).atStartOfDay());
        }
    }

    private static LocalDate parseDate(String value, String field) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        try {
            return LocalDate.parse(value.trim());
        } catch (DateTimeParseException ex) {
            throw new BusinessException(ResultCode.PARAM_ERROR, field + " 日期格式应为 yyyy-MM-dd");
        }
    }

    /**
     * 排序：用白名单 switch 而不是把 {@code sortField} 直接拼进 SQL。
     *
     * <p>非白名单取值不报错、直接回落到默认排序。原因是这里控制的是
     * 「列表怎么排」，不是「能不能拿到数据」—— 为此让整个列表 400
     * 对用户来说是莫名其妙的失败。</p>
     */
    private void applySort(LambdaQueryWrapper<CompanionOrder> wrapper, String sortField, String sortOrder) {
        boolean asc = "asc".equalsIgnoreCase(sortOrder);
        String field = sortField == null ? "" : sortField.trim().toLowerCase();
        switch (field) {
            case "visit_time" -> wrapper.orderBy(true, asc, CompanionOrder::getVisitTime);
            case "fee" -> wrapper.orderBy(true, asc, CompanionOrder::getFee);
            case "status" -> wrapper.orderBy(true, asc, CompanionOrder::getStatus);
            case "id" -> wrapper.orderBy(true, asc, CompanionOrder::getId);
            default -> wrapper.orderByDesc(CompanionOrder::getCreateTime)
                    .orderByDesc(CompanionOrder::getId);
        }
    }

    /* ================================================================== */
    /* 内部工具：杂项                                                       */
    /* ================================================================== */

    /** 由出生日期算年龄；日期为空返回 {@code null} 而不是 0 */
    private static Integer ageOf(ElderProfile elder) {
        if (elder.getBirthDate() == null) {
            return null;
        }
        int years = java.time.Period.between(elder.getBirthDate(), LocalDate.now()).getYears();
        return years < 0 ? null : years;
    }

    /** 空串或纯空白视为「没填」，统一归一成 {@code null} */
    private static String clearable(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    /**
     * 医院坐标归一。
     *
     * <p>规则：两个都传才生效；只传一个就当没传（返回两个 {@code null}）。
     * 半对坐标在库里是一条「看起来有定位、其实算不出距离」的记录 ——
     * M5 的距离校验会拿到 {@code null} 并且静默放行，比明确没有坐标更危险。</p>
     *
     * <p>顺带把精度归一到 6 位小数：库列是 {@code DECIMAL(10,6)}，
     * 不归一的话写进去的值与调用方传的值不是同一个数，
     * 事后复核打卡距离时会和接口返回的对不上。</p>
     *
     * @return 长度恒为 2 的数组：{@code [经度, 纬度]}，未提供时全为 {@code null}
     */
    private static BigDecimal[] normalizePoint(BigDecimal longitude, BigDecimal latitude) {
        if (longitude == null || latitude == null) {
            return new BigDecimal[]{null, null};
        }
        return new BigDecimal[]{
                longitude.setScale(6, RoundingMode.HALF_UP),
                latitude.setScale(6, RoundingMode.HALF_UP)};
    }

    /** 照片列表 → JSON 列；空列表按「没填」处理（存 {@code null} 而不是 {@code []}） */
    private String writePhotoList(List<String> photos) {
        if (photos == null || photos.isEmpty()) {
            return null;
        }
        if (photos.size() > MAX_SERVICE_PHOTOS) {
            throw new BusinessException(ResultCode.PARAM_ERROR, "服务照片最多 " + MAX_SERVICE_PHOTOS + " 张");
        }
        try {
            return objectMapper.writeValueAsString(photos);
        } catch (JsonProcessingException ex) {
            // 不打内容，只打长度：异常信息可能被日志采集带走
            log.warn("服务照片序列化失败 | size={}", photos.size());
            throw new BusinessException(ResultCode.PARAM_ERROR, "服务照片格式不正确");
        }
    }

    /** JSON 列 → 照片列表；历史脏数据不抛异常，只降级为「没有照片」 */
    private List<String> readPhotoList(String json) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            return objectMapper.readValue(json, new TypeReference<List<String>>() {
            });
        } catch (JsonProcessingException ex) {
            // 一条脏数据不该让整个订单详情打不开
            log.warn("订单服务照片 JSON 解析失败，已按空处理 | len={}", json.length());
            return null;
        }
    }
}
