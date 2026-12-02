<script setup>
/**
 * 订单详情（M-16 · docs/design/design.md §4）
 *
 * - 订单状态条 + 订单号
 * - 服务进度时间线（NlTimeline：6 打卡节点 + 订单终态，WebSocket 实时更新）
 * - 信息卡：就诊人 / 医院 + 科室 / 就诊时间 / 医院地址 / 服务费 / 结算方式
 * - 陪诊员信息卡（已接单才出现）
 * - 操作：按当前状态切换「取消订单 / 我要投诉 / 去评价」
 *
 * 数据来源（M4 + M5 已交付）：
 *   GET /api/order/{id}                 详情（全名、地址、备注、结算状态、服务小结、照片）
 *   GET /api/order/{id}/timeline        状态流转日志（含操作人快照与备注）
 *   GET /api/execution/{orderId}/checkins  6 节点打卡记录
 *   GET /api/execution/{orderId}/track     轨迹（地图折线，ADR-0022）
 *   GET /api/execution/{orderId}/location  最新位置快照（仅本单家属与陪诊员，ADR-0022）
 *   GET /api/order/{id}/recommend-companions  候选陪诊员推荐（V3.4，仅「待接单」时展示）
 *   GET /api/order/{id}/fulfillment     履约事件流水（V3.1；此前前端 0 调用，家属看不到催单进展）
 *   GET /api/exam-prep                  检查准备须知字典（V5；此前整块功能前端零入口）
 *   WS  /ws/progress?token=&orderId=     打卡时实时推送（含 LOCATION 位置事件）
 *
 * ⚠️ 三处与骨架版的实质差异：
 *   1. 删掉「已支付的费用将原路退回」—— **一期明令不做在线支付**
 *      （线上记账 + 线下结算），这句话描述了一个不存在的退款能力。
 *   2. 取消订单必须填原因：后端 `OrderCancelDTO.reason` 是 `@NotBlank`，
 *      且原因会写进双方可见的时间线。前端不收集就必然 400。
 *   3. 不再自己拼 `fee + pickupFee`：后端只有 `fee` 一个金额，
 *      详情另给 `actualFee`（实际结算）与 `paymentStatus`。
 *
 * ⚠️ 隐私口径：详情接口返回的是**全名**（`OrderVO.ofDetail`），
 *    因为访问者已通过 `OrderService#requireInvolved` 判定为该订单相关方。
 *    这不是泄露 —— 相关方本来就该看到完整信息。
 *
 * - 形态自适应：正文只写一份，由 NlPageShell 决定套 Mobile 还是 Desktop 壳（ADR-0007）
 */
import { ref, computed, onMounted, onBeforeUnmount, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { NlPageShell, NlCard, NlStatusChip, NlTimeline, NlReceiptCard, NlAvatar, NlNoticeBar, NlSkeleton, NlEmpty, NlMapPanel, NlVisitVoucherDialog } from '@/components'
import OrderFeeItems from '@/components/OrderFeeItems.vue'
import {
  getOrder, getOrderTimeline, getOrderFulfillment, cancelOrder, urgeOrder, recommendCompanions
} from '@/api/order'
import { listCheckins, getTrack, getLocation, connectProgressSocket } from '@/api/execution'
import { listFavoriteCompanions, addFavoriteCompanion, removeFavoriteCompanion } from '@/api/user'
import { getReviewByOrder } from '@/api/review'
import { buildDraftFromOrder } from '@/api/medication'
import { listExamPrep } from '@/api/examPrep'
import { getUserInfo } from '@/utils/auth'
import { saveMedicationDraft } from '@/utils/medicationDraft'
import { formatDateTime, CHECKIN_NODE_ORDER } from '@/utils/format'
import { checkinNodeText, TEXT_SCENE } from '@/utils/labels'
import {
  showFulfillmentBar,
  fulfillmentTone,
  waitMinutesText,
  canUrgeOrder
} from '@/utils/fulfillment'
import { promptThen } from '@/utils/confirm'
import { useOrderGuard } from '@/composables/useOrderGuard'

const route = useRoute()
const router = useRouter()
/** 当前登录用户（localStorage / sessionStorage 里的非敏感快照，与 user store 同源） */
const currentUser = getUserInfo()

/**
 * 订单 id 必须是**响应式**的：Vue Router 4 在「同一条路由记录只换 params」时会
 * 复用组件实例（onMounted 不再触发）。快照成常量就会出现「URL 是 B、页面还显示 A」，
 * 家属据此点的「去评价 / 取消」会作用到错误的订单上。
 * 范式参考 views/family/elder-health.vue 与 composables/useOrderInfo.js。
 */
const orderId = computed(() => route.params.id)
const order = ref(null)
const statusLogs = ref([])
const checkins = ref([])
const review = ref(null)
const loading = ref(true)
const loadError = ref(false)
const liveConnected = ref(false)
/** V3.1：催单按钮的 in-flight 态，避免连点 */
const urging = ref(false)

/* ==================== 实时位置（ADR-0022） ==================== */

/*
 * 数据源分三块，各司其职：
 *   ① GET /location   → 最新点（铺底，进页面立刻有东西看）
 *   ② GET /track      → 轨迹折线（与打卡点一起画）
 *   ③ WS LOCATION     → 增量更新最新点（不刷新页面）
 *
 * ⚠️ 可见性：`/location` 只允许本单家属与陪诊员。老人与管理员调会得 3004，
 *    所以这个卡片只应该在本页（FAMILY 专属路由）出现，不要往共享组件里搬。
 */
const locationInfo = ref(null)
const track = ref([])

/** 地图上的打卡点：只保留有坐标的（历史数据可能缺坐标） */
const mapCheckins = computed(() =>
  (checkins.value || [])
    .filter((c) => c.longitude && c.latitude)
    .map((c) => ({
      nodeLabel: c.nodeLabel,
      time: formatDateTime(c.checkinTime, ''),
      lng: c.longitude,
      lat: c.latitude
    }))
)

/** 地图上的陪诊员点；每秒刷新 staleSeconds 太重，直接用后端给的值 + 事件推送覆盖 */
const mapPoint = computed(() => {
  const info = locationInfo.value
  if (!info?.longitude || !info?.latitude) return null
  return {
    lng: info.longitude,
    lat: info.latitude,
    recordTime: info.recordTime,
    staleSeconds: info.staleSeconds
  }
})

/** 实时位置卡右上角的角标。
 *
 * ⚠️ 必须返回空串而不是 `false`：`NlCard` 的 `extra` 插槽是
 * `<slot name="extra">{{ extra }}</slot>`，插槽内容为空（v-if 全不成立）时
 * Vue 会回落到 fallback 内容，把 prop 默认值 `false` 直接渲染成文字 `false` ——
 * 2026-11-27 e2e 在家族订单详情页看到过这句荒唐的“false”。
 * 用空串做角标时既不会回落出 `false`，也不会多占一行。
 */
const liveBadge = computed(() => {
  if (locationInfo.value?.sharingEnabled === false) return '已暂停共享'
  return liveConnected.value ? '实时' : ''
})

/** 是否渲染「实时位置」卡：接单后才有位置可看，待接单时不该出现 */
async function loadLiveLocation() {
  const target = orderId.value
  if (!target) return
  const info = await getLocation(target).catch(() => null)
  if (String(target) !== String(orderId.value)) return
  locationInfo.value = info
  // 轨迹只在订单活着时拉：历史订单的折线对家属没有增量信息，只增加一次请求
  if (info) {
    const points = await getTrack(target).catch(() => [])
    if (String(target) !== String(orderId.value)) return
    track.value = (points || []).map((p) => ({ lng: p.longitude, lat: p.latitude }))
  }
}

/* ==================== 候选陪诊员推荐（V3.4 · T9） ==================== */

/*
 * 只在「待接单」时展示：订单一旦被接走，用户关心的是「谁在服务我」，
 * 而不是「还有谁可能来」—— 此时再列候选人只会制造噪音与误解。
 *
 * ⚠️ 推荐 ≠ 派单。该端点只做排序与解释，**不产生任何订单状态变更**，
 *    接单权仍在陪诊员。所以页面文案必须写明「最终由陪诊员确认接单」，
 *    不得出现「已指派 / 已分配 / 自动派单」这类暗示系统替用户拍板的表述。
 *
 * 三态：Loading（骨架）/ Empty（无候选）/ Error（可重试）。
 * 单块失败只降级候选区，不影响页面其余部分。
 */
const recommendLoading = ref(false)
const recommendError = ref(false)
const recommendTotal = ref(0)
const candidates = ref([])

/**
 * 五个维度 + 熟识度的展示名；得分全部由后端给出，
 * 前端只做「字段 → 标签」映射，不参与任何计算。
 *
 * V3.9 新增「熟识」：指定为专属 100 / 收藏为常用 70 / 服务过该老人 N 单。
 * 它是**推荐优先级**，不是「已派人」—— 后续文案红线同 ADR-0016 决策 4。
 */
const SCORE_DIMS = [
  { key: 'regionScore', label: '区域' },
  { key: 'timeScore', label: '时间' },
  { key: 'distanceScore', label: '距离' },
  { key: 'skillScore', label: '服务' },
  { key: 'ratingScore', label: '评分' },
  { key: 'affinityScore', label: '熟识' }
]

/* ---------------- 常用陪诊员收藏（V3.9） ---------------- */

/*
 * 两个状态必须分开存：
 *   · favoriteIds —— 「我已经收藏了谁」，来自 family_elder/{elderId}/favorite-companions；
 *   · onlyFavorite —— 仅前端筛选开关，不发请求（候选已一次性拉回，再发一次纯属浪费）。
 *
 * 收藏只影响**推荐排序**（后端熟识度维度），不产生任何订单归属变更。
 * 「收藏」按钮是把人加入名单，不是「派给他」—— 按钮文案与提示都不得暗示派单。
 */
const favoriteIds = ref([])
const onlyFavorite = ref(false)
/** 正在收藏 / 取消的那一位（按钮 loading 三态） */
const favoriteBusyId = ref(null)

const shownCandidates = computed(() =>
  onlyFavorite.value
    ? candidates.value.filter((c) => favoriteIds.value.includes(c.companionId))
    : candidates.value
)

async function loadFavorites() {
  const elderId = order.value?.elderId
  if (!elderId) {
    favoriteIds.value = []
    return
  }
  try {
    const data = await listFavoriteCompanions(elderId)
    favoriteIds.value = (Array.isArray(data) ? data : []).map((c) => c.companionId)
  } catch {
    // 收藏状态拿不到不该阻断候选展示：退化为「全部未收藏」，用户仍能看推荐
    favoriteIds.value = []
  }
}

/** 候选卡上的收藏开关：已收藏则取消，未收藏则收藏（默认 FAVORITE，不自动设专属） */
async function toggleFavorite(candidate) {
  const elderId = order.value?.elderId
  if (!elderId || favoriteBusyId.value) return
  const isFav = favoriteIds.value.includes(candidate.companionId)
  favoriteBusyId.value = candidate.companionId
  try {
    const data = isFav
      ? await removeFavoriteCompanion(elderId, candidate.companionId)
      : await addFavoriteCompanion(elderId, { companionId: candidate.companionId })
    favoriteIds.value = (Array.isArray(data) ? data : []).map((c) => c.companionId)
    ElMessage.success(isFav ? '已取消收藏' : '已加入常用陪诊员')
    // 收藏变化会改变熟识度得分 → 总分与排序都会变，必须重新拉候选。
    // 不本地改分：分数真源在后端，前端自己加 10 分就是第二份口径。
    await loadCandidates()
  } catch (e) {
    // 拦截器已统一弹过后端的 message（utils/request.js:113），这里**不再重复弹**。
    // 仅为 2014（上限）补一句可行动的提示：拦截器只报「已达上限」，
    // 家属需要知道「该怎么做」—— 先去取消一位。
    if (e?.code === 2014) {
      ElMessage.warning('请先在「我的常用陪诊员」里取消一位，再收藏新的')
    }
  } finally {
    favoriteBusyId.value = null
  }
}

async function loadCandidates() {
  // 只有「待接单」才需要候选推荐；其它状态下清空即可（模板也不会渲染这一块）
  if (order.value?.status !== 'PENDING') {
    candidates.value = []
    recommendTotal.value = 0
    recommendError.value = false
    recommendLoading.value = false
    return
  }
  recommendLoading.value = true
  recommendError.value = false
  try {
    const data = await recommendCompanions(orderId.value, { limit: 10 })
    candidates.value = data?.candidates || []
    recommendTotal.value = data?.total ?? candidates.value.length
  } catch {
    candidates.value = []
    recommendTotal.value = 0
    recommendError.value = true
  } finally {
    recommendLoading.value = false
  }
}

let socket = null

/* ================================================================== */
/* 履约记录（GET /order/{id}/fulfillment · FE-01 第 4 个断点）           */
/* ================================================================== */

/**
 * 履约事件流水：回答「这笔单现在等得怎么样了」与「它是怎么变成这样的」。
 *
 * 此前前端只读 `OrderVO` 里的 `fulfillmentRisk`，也就只知道「风险较高」三个字，
 * 不知道催过几次、谁催的、什么时候升的级。列表页看不出、详情页也看不出。
 */
const fulfillmentDetail = ref(null)

/** 只在有内容时展示：没有事件且没催过单，卡片是噪音 */
const hasFulfillmentRecord = computed(() => {
  const f = fulfillmentDetail.value
  if (!f) return false
  return (f.events?.length || 0) > 0 || (f.urgeCount || 0) > 0
})

/* ================================================================== */
/* 检查准备须知（GET /exam-prep · FE-01 第 5 个断点）                   */
/* ================================================================== */

/**
 * V5 交付的「检查准备须知」整块功能此前前端**零入口** —— 后端有字典、有接口、
 * 有免责声明，UI 上却找不到，评审问「检查准备在哪」会当场卡住。
 *
 * 这里做成按需拉取的弹层：字典是静态的，没必要进首页请求批次。
 */
const examPrepVisible = ref(false)
const examPrepLoading = ref(false)
const examPrepError = ref(false)
const examPrepItems = ref([])

/* ================================================================== */
/* 服务过程存证：可打印/导出的一次就医凭证包                             */
/* ================================================================== */
const voucherVisible = ref(false)

function openVoucher() {
  if (!isDisplayedOrderCurrent()) {
    ElMessage.warning('页面已切换到其它订单，请刷新后重试')
    return
  }
  voucherVisible.value = true
}

async function openExamPrep() {
  examPrepVisible.value = true
  if (examPrepItems.value.length) return   // 已拉过就不重复请求
  await loadExamPrep()
}

async function loadExamPrep() {
  examPrepLoading.value = true
  examPrepError.value = false
  try {
    examPrepItems.value = (await listExamPrep()) || []
  } catch {
    examPrepItems.value = []
    examPrepError.value = true
  } finally {
    examPrepLoading.value = false
  }
}

async function loadAll() {
  // 记下本次请求针对的订单：请求在途时 URL 可能又换了订单，回来时要能判断响应是否过期
  const target = orderId.value
  // 路由离开时 params.id 会先变 undefined（组件尚未卸载），实时推送的事件回调
  // 也可能在这时进来 —— 无 id 不发请求，否则会打出
  // /api/execution/undefined/checkins 这类废请求（V4V5 联调 DEF-1）
  if (!target) return
  try {
    // 四个请求互不依赖，并发拉取，减少首屏等待
    const [detail, logs, checks, rev, fulfill] = await Promise.all([
      getOrder(target),
      getOrderTimeline(target).catch(() => []),
      listCheckins(target).catch(() => []),
      getReviewByOrder(target).catch(() => null),
      // 履约详情失败只降级这一块，不影响订单主体
      getOrderFulfillment(target).catch(() => null)
    ])
    // 过期响应直接丢弃：否则会把上一单的数据挂在当前 URL 下（用户以为在看 B，其实在看 A）
    if (String(target) !== String(orderId.value)) return
    order.value = detail
    statusLogs.value = logs || []
    checkins.value = checks || []
    review.value = rev || null
    fulfillmentDetail.value = fulfill || null
    loadError.value = false
  } catch {
    if (String(target) !== String(orderId.value)) return
    loadError.value = true
  } finally {
    if (String(target) === String(orderId.value)) loading.value = false
  }
  // 候选推荐依赖详情里的订单状态（只有「待接单」才需要），
  // 故放在详情之后单独拉；它失败只降级候选区，不牵连页面其余部分。
  await loadCandidates()
  // 收藏 ids 在候选之后拉：候选渲染时为「未收藏」，收藏回来后再把按钮点亮。
  // 两个请求互不依赖，失败也互不牵连（收藏拿不到只是按钮显示不对）。
  await loadFavorites()

  // 实时位置（ADR-0022）：接单后才有意义；失败只降级地图卡，不影响页面其余部分。
  //
  // ⚠️ **刻意不 await**：这两个请求（/location + /track）与「建立 WS 订阅」无关，
  //    但排在它们之后会把 openSocket() 往后推 —— 在家属端刚进页面的那一两秒里，
  //    陪诊员恰好打卡的推送就会落在「还没订阅」的窗口里而丢掉。
  //    位置是「额外的」信息，不该挡住「进度推送」这条主链路。
  if (order.value?.companionId) {
    loadLiveLocation()
  } else {
    locationInfo.value = null
    track.value = []
  }
}

/* ==================== 履约状态条（V3.1 · T5） ==================== */

/*
 * 等级、文案、能否催单全部来自后端字段，前端只做「等级 → 视觉」的映射（utils/fulfillment）。
 * 不在待接单时整条消失 —— 订单被接走后继续挂着「等待时间较长」是在提示一件已经结束的事。
 */
const fulfillment = computed(() => {
  const o = order.value
  if (!showFulfillmentBar(o)) {
    return { visible: false }
  }
  const tone = fulfillmentTone(o.fulfillmentRisk)
  return {
    visible: true,
    toneKey: tone.key,
    toneRank: tone.rank,
    waitText: waitMinutesText(o.waitMinutes),
    canUrge: canUrgeOrder(o)
  }
})

async function doUrge() {
  urging.value = true
  try {
    await urgeOrder(orderId.value, {})
    ElMessage.success('已催促，陪诊员会尽快接单')
    await loadAll()
  } catch {
    // 3008 / 3009 的提示已由请求拦截器统一处理
  } finally {
    urging.value = false
  }
}

/* ==================== 服务进度时间线 ==================== */

/**
 * 把「订单状态流转」与「6 节点打卡」合成一条时间线。
 *
 * 为什么合并而不是只显示其中一个：
 *   只看状态流转，家属看不到「到院了 / 正在就诊」这些他真正关心的颗粒度；
 *   只看打卡，又漏掉「已接单 / 已完成」这两个订单级事件。
 */
const steps = computed(() => {
  const o = order.value
  if (!o) return []

  const nodes = []
  const doneCheckin = new Map((checkins.value || []).map((c) => [c.node, c]))

  // 1. 下单
  nodes.push({
    key: 'PENDING',
    label: '待接单',
    time: formatDateTime(o.createTime, ''),
    done: true
  })

  // 2. 已接单
  const accepted = !!o.companionId
  nodes.push({
    key: 'ACCEPTED',
    label: '已接单',
    time: accepted ? formatDateTime(o.acceptTime, '') : '',
    desc: accepted && o.companionName ? `陪诊员 ${o.companionName}` : '',
    done: accepted
  })

  // 3. 六个打卡节点。订单取消后后续节点不再有意义，但仍把已打过的显示出来
  CHECKIN_NODE_ORDER.forEach((nodeName) => {
    const c = doneCheckin.get(nodeName)
    nodes.push({
      key: nodeName,
      label: c?.nodeLabel || nodeLabel(nodeName),
      time: c ? formatDateTime(c.checkinTime, '') : '',
      // 异常打卡（超出距离阈值）要显式提示，否则家属不知道这次打卡有问题
      desc: c?.isAbnormal ? '该次打卡超出约定距离，已标记为异常' : c?.address || '',
      done: !!c
    })
  })

  // 4. 完成 / 已评价
  const finished = o.status === 'COMPLETED' || o.status === 'REVIEWED'
  nodes.push({
    key: 'COMPLETED',
    label: '服务完成',
    time: finished ? formatDateTime(o.finishTime, '') : '',
    desc: o.serviceSummary || '',
    done: finished
  })
  nodes.push({
    key: 'REVIEWED',
    label: '已评价',
    time: o.status === 'REVIEWED' ? formatDateTime(o.finishTime, '') : '',
    done: o.status === 'REVIEWED'
  })

  // 已取消：把取消作为终态节点插进来。不插的话时间线会停在一个中间节点上，
  // 家属会以为服务还在进行
  if (o.status === 'CANCELLED') {
    nodes.push({
      key: 'CANCELLED',
      label: '订单已取消',
      time: formatDateTime(o.cancelTime, ''),
      desc: o.cancelReason || '',
      done: true
    })
  }

  // 标记 current：第一个未完成节点。
  // 已取消的订单不再有「进行中」的节点，避免出现「已取消但显示就诊中正在等你」的矛盾画面
  let currentAssigned = false
  return nodes.map((n) => {
    if (n.done) return { ...n, status: 'done' }
    if (!currentAssigned && o.status !== 'CANCELLED') {
      currentAssigned = true
      return { ...n, status: 'current' }
    }
    return { ...n, status: 'todo' }
  })
})

/** 时间轴节点文案：取 utils/labels 的「家属视角」场景，不再维护第四张表 */

/** 时间轴节点文案：取 utils/labels 的「家属视角」场景，不再维护第四张表 */
function nodeLabel(node) {
  return checkinNodeText(node, {
    scene: TEXT_SCENE.FAMILY_TIMELINE,
    serviceType: order.value?.serviceType
  })
}

/** 是否有进行中的服务（决定要不要开实时推送） */
const isLive = computed(() =>
  order.value && (order.value.status === 'ACCEPTED' || order.value.status === 'IN_SERVICE')
)

/** 是否处于「待接单」（决定候选推荐区是否渲染） */
const isPending = computed(() => order.value?.status === 'PENDING')

const canCancel = computed(() => isPending.value)
const canReview = computed(() => order.value?.status === 'COMPLETED')
const canComplaint = computed(() =>
  order.value && ['COMPLETED', 'REVIEWED'].includes(order.value.status)
)

/**
 * V4 · P1-2：只有「下单家属本人 + 订单 COMPLETED/REVIEWED + 服务小结非空」才出现「转入用药计划」。
 * 后端还会再校验一遍（非本人 3004、状态/小结 409），前端隐藏只是减少无效点击。
 */
const canBuildMedicationDraft = computed(() =>
  ['COMPLETED', 'REVIEWED'].includes(order.value?.status) &&
  !!String(order.value?.serviceSummary || '').trim() &&
  currentUser?.role === 'FAMILY' &&
  String(currentUser?.id) === String(order.value?.familyId)
)

/* ==================== 实时推送 ==================== */

function openSocket() {
  if (!isLive.value) return
  try {
    socket = connectProgressSocket(orderId.value, {
      onStatus: (s) => {
        liveConnected.value = s === 'open'
      },
      onEvent: (payload) => {
        // PONG 是心跳回应，不是业务事件
        if (payload?.type === 'ORDER_PROGRESS') {
          loadAll()
          return
        }
        // 位置事件：只更新地图相关字段，不重拉整页 ——
        // 30 秒一次重拉订单详情 + 时间线 + 打卡 + 评价（4 个请求）是浪费，
        // 而且会把用户正在看的弹窗 / 表单洗掉
        if (payload?.type === 'LOCATION') {
          const d = payload.data || {}
          locationInfo.value = {
            ...(locationInfo.value || {}),
            longitude: d.longitude,
            latitude: d.latitude,
            recordTime: d.recordTime,
            distanceMeters: d.distanceMeters,
            sharingEnabled: d.sharingEnabled !== false,
            staleSeconds: d.staleSeconds ?? 0
          }
          return
        }
        if (payload?.type === 'LOCATION_PAUSED') {
          // 暂停必须显式反映到 UI：冻住的点会被读成「出事了」
          locationInfo.value = { ...(locationInfo.value || {}), sharingEnabled: false }
        }
      }
    })
  } catch {
    // 推送连不上不影响页面可用性：进度快照已经拉过一次，
    // 用户手动下拉刷新也能拿到最新状态
    liveConnected.value = false
  }
}

/** 断开推送订阅（换订单 / 组件卸载都要走这里） */
function closeSocket() {
  socket?.close()
  socket = null
  liveConnected.value = false
}

/**
 * URL 里的订单 id 与页面正在展示的订单 id 是否一致。
 *
 * 实现细节（两个 id 相等）已收进 `composables/useOrderGuard`：
 * 这条规则原先在本视图、`companion/execute.vue`、`order-review.vue`、
 * `order-complaint.vue` 里逐字复制了四份，四份语义已经不一致。
 */
const { canAct: isDisplayedOrderCurrent } = useOrderGuard(orderId, () => order.value)

/* ==================== 操作 ==================== */

async function doCancel() {
  // 二次校验：页面显示的订单必须就是 URL 指向的订单，否则拒绝提交
  if (!isDisplayedOrderCurrent()) {
    ElMessage.warning('页面已切换到其它订单，请刷新后重试')
    return
  }
  // promptThen 返回用户输入的文本；用户点「再想想」时返回 null（不发请求）
  const reason = await promptThen(() =>
    ElMessageBox.prompt(
      '取消原因会同时展示给陪诊员，请简单说明（如：老人临时身体不适）。',
      '取消订单',
      {
        confirmButtonText: '确认取消',
        cancelButtonText: '再想想',
        inputPlaceholder: '请输入取消原因（必填）',
        inputValidator: (v) => (v && v.trim().length > 0 ? true : '请填写取消原因'),
        type: 'warning'
      }
    )
  )
  if (reason == null) return

  try {
    await cancelOrder(orderId.value, { reason: reason.trim() })
    ElMessage.success('订单已取消')
    await loadAll()
  } catch {
    // 提示已由拦截器统一处理（例如 3006 当前状态不允许取消）
  }
}

function goReview() {
  router.push(`/family/order/${orderId.value}/review`)
}
function goComplaint() {
  router.push(`/family/order/${orderId.value}/complaint`)
}

/* ==================== 转入用药计划（V4 · P1-2） ==================== */

/*
 * 合规口径：弹窗内**没有任何剂量输入框**。
 * 家属只填写药名 / 每日次数 / 时间点，后端只做药品字典匹配并回显草稿；
 * 用量必须在用药计划页按医嘱自行补齐 —— 系统不生成、不推断、不建议。
 */
const draftDialog = ref(false)
const draftSaving = ref(false)
const draftRows = ref([])

const DRAFT_TIME_PATTERN = /^([01]\d|2[0-3]):[0-5]\d$/

function openDraftDialog() {
  if (!isDisplayedOrderCurrent()) {
    ElMessage.warning('页面已切换到其它订单，请刷新后重试')
    return
  }
  draftRows.value = [{ drugName: '', frequency: 1, timePoint: '08:00' }]
  draftDialog.value = true
}

function addDraftRow() {
  if (draftRows.value.length >= 10) {
    ElMessage.warning('最多添加 10 项草稿')
    return
  }
  draftRows.value.push({ drugName: '', frequency: 1, timePoint: '08:00' })
}

function removeDraftRow(index) {
  if (draftRows.value.length > 1) draftRows.value.splice(index, 1)
}

async function submitDraft() {
  const rows = draftRows.value
  for (let i = 0; i < rows.length; i += 1) {
    const row = rows[i]
    if (!String(row.drugName || '').trim()) {
      ElMessage.warning(`第 ${i + 1} 项：请填写药品名`)
      return
    }
    if (!Number.isInteger(row.frequency) || row.frequency < 1 || row.frequency > 4) {
      ElMessage.warning(`第 ${i + 1} 项：每日次数须为 1–4 次`)
      return
    }
    if (!DRAFT_TIME_PATTERN.test(String(row.timePoint || ''))) {
      ElMessage.warning(`第 ${i + 1} 项：时间点格式应为 HH:mm`)
      return
    }
  }

  draftSaving.value = true
  try {
    const data = await buildDraftFromOrder(orderId.value, {
      elderId: order.value.elderId,
      items: rows.map((row) => ({
        drugName: row.drugName.trim(),
        frequency: Number(row.frequency),
        timePoint: row.timePoint
      }))
    })
    saveMedicationDraft({
      orderId: data?.orderId ?? Number(orderId.value),
      elderId: order.value.elderId,
      items: data?.items || [],
      ttlMinutes: data?.draftTtlMinutes
    })
    draftDialog.value = false
    ElMessage.success('草稿已生成，请在用药计划页补齐用量')
    router.push('/family/medication')
  } catch (err) {
    // 拦截器已弹通用错误提示；11002 是「已转过」而非失败，改成精确引导并直接带家属去用药计划页。
    if (err?.code === 11002) {
      ElMessage.closeAll()
      ElMessage.warning('该订单已生成过用药计划草稿，正在带你去继续填写')
      draftDialog.value = false
      router.push('/family/medication')
    }
  } finally {
    draftSaving.value = false
  }
}

/**
 * 加载 + 重连推送。切换订单时必须先断开旧订阅再按新订单重连，
 * 否则会出现「推送的是 A、页面看的是 B」。
 */
async function loadAndConnect() {
  // 路由离开（params.id → undefined）时组件还没卸载，watch 会先于卸载触发：
  // 此时既不重拉也不重连（V4V5 联调 DEF-1）
  if (!orderId.value) return
  voucherVisible.value = false
  closeSocket()
  // 换订单时重新点亮骨架：旧订单的内容不能继续挂在新的 URL 下
  loading.value = true
  await loadAll()
  openSocket()
}

onMounted(loadAndConnect)

// 同一条路由记录只换 params 时组件实例会被复用，onMounted 不再触发 —— 这里补上重拉
watch(orderId, loadAndConnect)

onBeforeUnmount(() => {
  // 必须主动关闭：不关的话离开页面后 WebSocket 还挂着，
  // 用户来回进出几次就会堆出好几条订阅，服务端侧每个会话都占资源
  closeSocket()
})
</script>

<template>
  <NlPageShell title="订单详情">
    <NlSkeleton v-if="loading" :count="3" class="pad" />

    <NlEmpty
      v-else-if="loadError || !order"
      type="network"
      title="订单加载失败"
      description="请检查网络后重试，或返回订单列表"
      action-text="重新加载"
      @action="loadAll"
    />

    <template v-else>
      <NlNoticeBar :tone="liveConnected ? 'primary' : 'warning'">
        <template v-if="liveConnected">进度实时推送中 · 陪诊员每完成一个节点会即时通知</template>
        <template v-else-if="isLive">实时推送未连接 · 进度更新可能有延迟，请稍后重新进入页面查看</template>
        <template v-else>本服务为线下结算，平台不代收费用</template>
      </NlNoticeBar>

      <!-- 履约状态条：图标 + 文案 + 左侧色条。不用纯红 alarming 底色（老人模式下情绪负担过重） -->
      <div v-if="fulfillment.visible" class="fulfillment" :class="`is-${fulfillment.toneKey}`" role="status">
        <span class="fulfillment__bar" aria-hidden="true" />
        <span class="fulfillment__icon" aria-hidden="true">
          <svg viewBox="0 0 20 20" width="18" height="18" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round">
            <circle cx="10" cy="10" r="7.5" />
            <template v-if="fulfillment.toneRank >= 1">
              <path d="M10 5.6v4.8" />
              <circle cx="10" cy="13.6" r="0.9" fill="currentColor" stroke="none" />
            </template>
          </svg>
        </span>
        <div class="fulfillment__body">
          <div class="fulfillment__label">{{ order.fulfillmentRiskLabel }}</div>
          <div v-if="fulfillment.waitText" class="fulfillment__wait">{{ fulfillment.waitText }}</div>
        </div>
        <el-button
          v-if="fulfillment.canUrge"
          class="fulfillment__urge"
          type="primary"
          plain
          round
          :loading="urging"
          @click="doUrge"
        >
          催促接单
        </el-button>
      </div>

      <!-- 履约记录（V3.1）：把「等多久 / 催过几次 / 谁催的」摊开给家属看。
           只在真有内容时出现 —— 刚下单且无人催时这块是噪音。 -->
      <NlCard v-if="hasFulfillmentRecord" title="履约记录" plain>
        <div class="fulfil__summary">
          <span v-if="fulfillmentDetail?.waitMinutes != null" class="nl-caption">
            当前等待 <b class="is-num">{{ fulfillmentDetail.waitMinutes }}</b> 分钟
          </span>
          <span v-if="fulfillmentDetail?.urgeCount != null" class="nl-caption">
            累计催单 <b class="is-num">{{ fulfillmentDetail.urgeCount }}</b> 次
          </span>
        </div>
        <ol v-if="fulfillmentDetail?.events?.length" class="fulfil__events">
          <li v-for="(e, i) in fulfillmentDetail.events" :key="`${e.operateTime}-${i}`" class="fulfil__event">
            <span class="fulfil__dot" aria-hidden="true" />
            <div class="fulfil__body">
              <div class="fulfil__label">
                {{ e.eventLabel || e.eventType }}
                <span v-if="e.toRiskLabel" class="nl-caption nl-text-muted">→ {{ e.toRiskLabel }}</span>
              </div>
              <div v-if="e.remark" class="nl-caption nl-text-weak">{{ e.remark }}</div>
              <div class="nl-caption nl-text-weak is-num">{{ formatDateTime(e.operateTime) }}</div>
            </div>
          </li>
        </ol>
        <p v-else class="nl-caption nl-text-muted">暂无履约事件</p>
      </NlCard>

      <!-- 订单概览 -->
      <NlCard>
        <div class="overview">
          <div>
            <div class="nl-h2 is-num">{{ order.orderNo }}</div>
            <div class="nl-caption nl-text-muted">下单时间 {{ formatDateTime(order.createTime) }}</div>
          </div>
          <NlStatusChip :status="order.status" :text="order.statusLabel" />
        </div>
        <div class="overview-actions">
          <el-button v-if="order.companionId" type="primary" plain @click="router.push(`/chat/${orderId}`)">联系对方</el-button>
          <!-- V3.7 智能助手：带上本单 ID 进去，助手才能解释这一单的候选陪诊员
               （匹配结果是订单锚定的 —— 没有 orderId 就只能讲平台规则）。
               ⚠️ 助手只解释、不改排序，也不产生任何订单状态变更。 -->
          <el-button type="primary" plain @click="router.push(`/family/assistant?orderId=${orderId}`)">
            问助手
          </el-button>
          <!-- FE-01：V5 的「检查准备须知」此前前端零入口，整块已交付功能在 UI 上不存在 -->
          <el-button plain @click="openExamPrep">检查准备</el-button>
          <!-- 服务过程存证：可打印 / 导出 PDF 的一次就医凭证包 -->
          <el-button type="primary" plain @click="openVoucher">就医凭证包</el-button>
        </div>
      </NlCard>

      <!-- 候选陪诊员推荐（V3.4 · T9）
           ⚠️ 只做推荐，不产生任何订单状态变更 —— 接单权仍在陪诊员。
              文案必须写明「最终由陪诊员确认接单」，不得出现暗示自动派单的表述。 -->
      <NlCard v-if="isPending" title="系统正在为你匹配" class="cand-card">
        <template #extra>
          <span class="nl-caption nl-text-muted">符合条件 {{ recommendTotal }} 位</span>
        </template>

        <NlSkeleton v-if="recommendLoading" :count="2" />

        <NlEmpty
          v-else-if="recommendError"
          type="network"
          title="匹配信息加载失败"
          description="请检查网络后重试"
          action-text="重试"
          @action="loadCandidates"
        />

        <NlEmpty
          v-else-if="!candidates.length"
          type="empty"
          title="暂无匹配候选"
          description="陪诊员会在大厅看到你的订单，由对方决定是否接单"
        />

        <template v-else>
          <!-- 只看常用（V3.9）：纯前端筛选，不重发请求 —— 候选已一次性拉回。
               仅在确实有收藏时显示，否则这个开关永远筛出空列表。 -->
          <div v-if="favoriteIds.length" class="cand-filter">
            <el-checkbox v-model="onlyFavorite" size="small">只看我的常用陪诊员</el-checkbox>
            <span class="nl-caption nl-text-muted">已收藏 {{ favoriteIds.length }} 位</span>
          </div>

          <NlEmpty
            v-if="!shownCandidates.length"
            type="empty"
            title="你的常用陪诊员暂未出现在候选中"
            description="他们可能当前休息、资质待审或档期已占"
            action-text="查看全部候选"
            @action="onlyFavorite = false"
          />

          <ul v-else class="cand">
            <li v-for="c in shownCandidates" :key="c.companionId" class="cand__item">
              <div class="cand__head">
                <span class="cand__name">{{ c.companionName }}</span>
                <span class="cand__score is-num">综合 {{ c.totalScore }} 分</span>
              </div>
              <div class="cand__dims">
                <span v-for="d in SCORE_DIMS" :key="d.key" class="cand__dim">
                  {{ d.label }} {{ c[d.key] ?? 0 }}
                </span>
              </div>
              <ul v-if="c.reasons?.length" class="cand__reasons">
                <li v-for="(r, i) in c.reasons" :key="i">{{ r }}</li>
              </ul>
              <ul v-if="c.mismatches?.length" class="cand__mismatches">
                <li v-for="(m, i) in c.mismatches" :key="i">{{ m }}</li>
              </ul>
              <ul v-if="c.notes?.length" class="cand__notes">
                <li v-for="(n, i) in c.notes" :key="i">{{ n }}</li>
              </ul>

              <!-- 收藏开关（V3.9）：把这个人加入「常客名单」，提高下次推荐的熟识度。
                   ⚠️ 它不是「选他」「派给他」—— 接单权仍在陪诊员。 -->
              <div class="cand__ops">
                <el-button
                  link
                  size="small"
                  :type="favoriteIds.includes(c.companionId) ? 'warning' : 'primary'"
                  :loading="favoriteBusyId === c.companionId"
                  :disabled="!!favoriteBusyId && favoriteBusyId !== c.companionId"
                  @click="toggleFavorite(c)"
                >
                  {{ favoriteIds.includes(c.companionId) ? '已收藏 · 取消' : '收藏为常用' }}
                </el-button>
              </div>
            </li>
          </ul>
        </template>

        <p class="cand-card__note nl-caption nl-text-weak">
          推荐仅供参考，最终由陪诊员本人确认接单；接单前订单状态不会改变。
        </p>
      </NlCard>

      <!-- 陪诊员 -->
      <NlCard v-if="order.companionName" plain>
        <template #title><span class="nl-h2">陪诊员</span></template>
        <div class="comp">
          <NlAvatar :fallback="order.companionName.slice(0, 1)" :size="48" tone="warning" />
          <div class="comp__body">
            <div class="comp__name">{{ order.companionName }}</div>
            <div class="nl-caption nl-text-muted">
              <template v-if="order.acceptTime">接单时间 {{ formatDateTime(order.acceptTime) }}</template>
              <template v-else>已接单</template>
            </div>
          </div>
        </div>
      </NlCard>

      <!-- 实时位置（ADR-0022）：接单后才有位置可看；地图打不开时自动降级为文字卡片 -->
      <NlCard v-if="order.companionId" title="实时位置" :extra="liveBadge">
        <NlMapPanel
          :order-lng="locationInfo?.orderLongitude ?? null"
          :order-lat="locationInfo?.orderLatitude ?? null"
          :point="mapPoint"
          :track="track"
          :checkins="mapCheckins"
          :distance-meters="locationInfo?.distanceMeters ?? null"
          :sharing-enabled="locationInfo?.sharingEnabled !== false"
          :height="220"
        />
      </NlCard>

      <!-- 服务进度 -->
      <NlCard title="服务进度">
        <NlTimeline :steps="steps" />
        <div v-if="order.servicePhotos?.length" class="photos">
          <p class="nl-caption nl-text-muted">服务现场 / 取药凭证</p>
          <div class="photos__grid">
            <img v-for="(p, i) in order.servicePhotos" :key="i" :src="p" alt="服务照片" />
          </div>
        </div>
      </NlCard>

      <!-- 就诊小结：§5.3 的票据式凭证卡（编号 + 虚线撕口 + 时间戳 + 审计标记）。
           §1.1 原则二要求「关键节点带时间戳、编号、操作人」，这三样都在这里。 -->
      <NlReceiptCard
        v-if="order.serviceSummary"
        :no="order.orderNo"
        title="就诊小结"
        :time="formatDateTime(order.finishTime)"
        :operator="order.companionName ? `${order.companionName} 记录` : ''"
        :marks="['不可撤销']"
      >
        {{ order.serviceSummary }}
      </NlReceiptCard>

      <!-- 订单信息 -->
      <NlCard title="订单信息" plain>
        <ul class="info">
          <li>
            <span>就诊人</span>
            <span>{{ order.elderName }}<template v-if="order.elderAge != null"> · {{ order.elderAge }} 岁</template></span>
          </li>
          <li><span>服务类型</span><span>{{ order.serviceTypeLabel || '—' }}</span></li>
          <!-- ADR-0025：代办类没有医院 / 科室；「地址」对代办类是取送地点 -->
          <li v-if="order.hospital">
            <span>医院</span>
            <span>{{ order.hospital }}<template v-if="order.department"> · {{ order.department }}</template></span>
          </li>
          <li><span>就诊时间</span><span class="is-num">{{ formatDateTime(order.visitTime) }}</span></li>
          <li><span>服务地址</span><span class="info__addr">{{ order.address }}</span></li>
          <li v-if="order.remark"><span>备注</span><span class="info__addr">{{ order.remark }}</span></li>
          <li class="info__fee">
            <span>服务费</span>
            <span class="is-num info__fee-val">¥{{ order.fee }}</span>
          </li>
          <li>
            <span>结算方式</span>
            <span>{{ order.paymentStatusLabel || '线上记账 + 线下结算' }}</span>
          </li>
          <li v-if="order.cancelReason">
            <span>取消原因</span>
            <span class="info__addr">{{ order.cancelReason }}</span>
          </li>
        </ul>
      </NlCard>

      <!-- 费用明细（ADR-0009：代垫/服务费分账，明细是真源、actual_fee 是汇总缓存） -->
      <NlCard title="费用明细" plain>
        <OrderFeeItems :order-id="orderId" />
      </NlCard>

      <!-- 我的评价（E4 评价公信力闭环） -->
      <!--
        byOrder 接口总是返回该订单的评价（含 is_valid=0 的），
        无效评价仍对相关方可见但带「平台已裁定为无效评价」灰色标注；
        公开列表与聚合口径已在后端过滤掉，订单详情是「相关方能看到自己
        提交过什么、收到什么回复、是否被裁定」的唯一视角。
      -->
      <NlCard v-if="review" title="我的评价">
        <div class="review">
          <div class="review__head">
            <span class="review__score">{{ review.score }} 星</span>
            <span class="review__time">{{ formatDateTime(review.createTime) }}</span>
            <el-tag
              v-if="review.isValid === false"
              type="info"
              effect="plain"
              size="small"
              class="review__invalid"
            >
              平台已裁定为无效评价
            </el-tag>
          </div>
          <div v-if="review.content" class="review__content">{{ review.content }}</div>
          <div v-if="review.tags?.length" class="review__tags">
            <span v-for="t in review.tags" :key="t" class="review__tag">{{ t }}</span>
          </div>
          <div v-if="review.companionReply" class="review__reply">
            <div class="review__reply-label">
              陪诊员回复 · {{ formatDateTime(review.replyTime) }}
            </div>
            <div class="review__reply-body">{{ review.companionReply }}</div>
          </div>
        </div>
      </NlCard>

      <!-- 操作记录（含操作人快照与备注，来自 order_status_log） -->
      <NlCard v-if="statusLogs.length" title="操作记录" plain>
        <ul class="logs">
          <li v-for="(l, i) in statusLogs" :key="i">
            <span class="logs__time is-num">{{ formatDateTime(l.operateTime) }}</span>
            <span class="logs__main">
              <strong>{{ l.statusLabel }}</strong>
              <template v-if="l.operatorName"> · {{ l.operatorName }}</template>
            </span>
            <span v-if="l.remark" class="nl-caption nl-text-muted logs__remark">{{ l.remark }}</span>
          </li>
        </ul>
      </NlCard>

      <!-- 操作栏
           视觉层级（P2-6）：「取消订单」是破坏性动作 → danger；
           「我要投诉」是次要入口 → plain（弱边框白底）；
           「去评价」是本页唯一主 CTA → primary 实心。
           三个按钮原先视觉权重完全一样，用户分不清该点哪个。 -->
      <section class="actions">
        <el-button v-if="canCancel" type="danger" round @click="doCancel">取消订单</el-button>
        <el-button v-if="canComplaint" plain round @click="goComplaint">我要投诉</el-button>
        <el-button v-if="canBuildMedicationDraft" plain round @click="openDraftDialog">转入用药计划</el-button>
        <el-button v-if="canReview" type="primary" round @click="goReview">去评价</el-button>
      </section>

      <!-- 转入用药计划（V4 · P1-2）：只填药名 / 次数 / 时间点，弹窗内刻意没有剂量输入框 -->
      <el-dialog
        v-model="draftDialog"
        title="转入用药计划"
        width="92%"
        top="5vh"
        append-to-body
      >
        <NlNoticeBar tone="info" icon>
          请自行填写药品名、每日次数与时间点；用量请按医嘱在用药计划页自行填写，系统不生成也不提供剂量建议。
        </NlNoticeBar>

        <div class="draft-summary">
          <p class="draft-summary__label">服务小结（只读）</p>
          <p class="draft-summary__text">{{ order?.serviceSummary }}</p>
        </div>

        <div
          v-for="(row, i) in draftRows"
          :key="i"
          class="draft-row"
        >
          <el-input
            v-model="row.drugName"
            placeholder="药品名，如「苯磺酸氨氯地平片」"
            maxlength="100"
          />
          <el-select v-model="row.frequency" style="width: 110px">
            <el-option v-for="n in 4" :key="n" :label="`每日 ${n} 次`" :value="n" />
          </el-select>
          <el-time-picker
            v-model="row.timePoint"
            value-format="HH:mm"
            format="HH:mm"
            placeholder="HH:mm"
            style="width: 130px"
          />
          <el-button
            text
            type="danger"
            size="small"
            :disabled="draftRows.length === 1"
            @click="removeDraftRow(i)"
          >
            删除
          </el-button>
        </div>

        <el-button text type="primary" size="small" @click="addDraftRow">
          + 添加一项（最多 10 项）
        </el-button>

        <template #footer>
          <el-button @click="draftDialog = false">取消</el-button>
          <el-button type="primary" :loading="draftSaving" @click="submitDraft">
            生成草稿并继续
          </el-button>
        </template>
      </el-dialog>

      <!-- 一次就医服务过程存证凭证包（弹窗预览 + 打印 / 导出 PDF） -->
      <NlVisitVoucherDialog
        v-model="voucherVisible"
        :order="order"
        :checkins="checkins"
        :status-logs="statusLogs"
        :review="review"
      />
    </template>

      <!-- 检查准备须知（GET /api/exam-prep）：静态字典，每条 remark 自带来源与免责声明。
           ⚠️ 原样展示，不得截掉免责段 —— 这是本模块的合规要求（docs/api/14-exam-prep.md）。 -->
      <el-dialog v-model="examPrepVisible" title="检查准备须知" width="92%">
        <NlSkeleton v-if="examPrepLoading" :count="3" />
        <NlEmpty
          v-else-if="examPrepError"
          type="network"
          title="须知加载失败"
          description="请检查网络后重试"
          action-text="重试"
          @action="loadExamPrep"
        />
        <template v-else>
          <NlEmpty
            v-if="!examPrepItems.length"
            title="暂无检查准备条目"
            description="当前没有可展示的检查须知"
          />
          <ul v-else class="prep">
            <li v-for="item in examPrepItems" :key="item.code" class="prep__item">
              <div class="prep__name">{{ item.name }}</div>
              <div v-if="item.requirement" class="prep__req">{{ item.requirement }}</div>
              <p v-if="item.remark" class="prep__remark">{{ item.remark }}</p>
            </li>
          </ul>
        </template>
      </el-dialog>
  </NlPageShell>
</template>

<style scoped lang="scss">
@use '@/styles/variables.scss' as *;

.pad {
  padding: 0 var(--nl-gutter);
}

.overview-actions {
  display: flex;
  flex-wrap: wrap;
  gap: var(--nl-space-2);
  margin-top: var(--nl-space-3);

  :deep(.el-button + .el-button) {
    margin-left: 0;
  }
}

/* V4 · P1-2 转为药计划弹窗：只读小结 + 家属填写行 */
.draft-summary {
  margin: var(--nl-space-3) 0;
  padding: var(--nl-space-3);
  background: var(--nl-bg-sunken);
  border-radius: var(--nl-radius-card);

  &__label {
    margin: 0 0 4px;
    font-size: var(--nl-font-caption);
    color: var(--nl-text-2);
  }

  &__text {
    margin: 0;
    font-size: var(--nl-font-body);
    color: var(--nl-text-1);
    white-space: pre-wrap;
  }
}

.draft-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--nl-space-2);
  margin-bottom: var(--nl-space-2);
}

/* 履约状态条：颜色只走 --tone（色条与图标），正文色固定走 --nl-text-1，
   这样四档的风险等级不会因为令牌色差而牺牲文案对比度 */
.fulfillment {
  --tone: var(--nl-border-strong);
  display: flex;
  align-items: center;
  gap: var(--nl-space-3);
  margin: 0 var(--nl-gutter) var(--nl-space-3);
  padding: var(--nl-space-3);
  padding-left: 0;
  background: var(--nl-bg-card);
  border: 1px solid var(--nl-border);
  border-radius: var(--nl-radius-card);

  &.is-warning { --tone: var(--nl-warning-text); }
  &.is-urgent { --tone: var(--nl-danger-text); }
  &.is-manual { --tone: var(--nl-purple-text); }

  &__bar {
    align-self: stretch;
    flex-shrink: 0;
    width: 4px;
    background: var(--tone);
    border-radius: var(--nl-radius-card) 0 0 var(--nl-radius-card);
  }

  &__icon {
    display: flex;
    flex-shrink: 0;
    color: var(--tone);
  }

  &__body {
    flex: 1;
    min-width: 0;
  }

  &__label {
    font-size: var(--nl-font-body);
    font-weight: 600;
    color: var(--nl-text-1);
  }

  &__wait {
    margin-top: 2px;
    font-size: var(--nl-font-caption);
    color: var(--nl-text-2);
  }

  /* 触控高度走令牌，老人模式下自动抬到 56px */
  &__urge {
    flex-shrink: 0;
    min-height: var(--nl-touch-min);
  }
}

.overview {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--nl-space-3);
}

.comp {
  display: flex;
  gap: var(--nl-space-3);
  align-items: center;

  &__body {
    flex: 1;
  }

  &__name {
    font-size: var(--nl-font-h3);
    font-weight: 600;
  }
}

/* 候选陪诊员推荐（V3.4 · T9） */
.cand-card {
  &__note {
    margin: var(--nl-space-3) 0 0;
  }
}

.cand {
  display: flex;
  flex-direction: column;
  gap: var(--nl-space-3);
  padding: 0;
  margin: 0;
  list-style: none;

  &__item {
    padding: var(--nl-space-3);
    background: var(--nl-bg-sunken);
    border: 1px solid var(--nl-border);
    border-radius: var(--nl-radius-card);
  }

  &__head {
    display: flex;
    align-items: baseline;
    justify-content: space-between;
    gap: var(--nl-space-2);
  }

  &__name {
    font-size: var(--nl-font-h3);
    font-weight: 600;
    color: var(--nl-text-1);
  }

  &__score {
    flex-shrink: 0;
    font-size: var(--nl-font-h3);
    font-weight: 700;
    color: var(--nl-primary-text);
  }

  /* 维度得分药丸：flex-wrap 兜底，375px 窄屏不横向溢出 */
  &__dims {
    display: flex;
    flex-wrap: wrap;
    gap: var(--nl-space-2);
    margin-top: var(--nl-space-2);
  }

  &__dim {
    padding: 2px 10px;
    font-size: var(--nl-font-caption);
    color: var(--nl-text-2);
    background: var(--nl-bg-card);
    border: 1px solid var(--nl-border);
    border-radius: var(--nl-radius-pill);
  }

  &__reasons,
  &__mismatches,
  &__notes {
    padding: 0;
    margin: var(--nl-space-2) 0 0;
    list-style: none;
  }

  &__reasons li {
    font-size: var(--nl-font-caption);
    color: var(--nl-text-2);
    line-height: 1.6;
  }

  /* 未命中说明：这一维得了 0 分（跨城市 / 超出服务半径）——
     它是「为什么排这么后」，不是加分项，视觉上比命中理由弱一级 */
  &__mismatches li {
    font-size: var(--nl-font-caption);
    color: var(--nl-text-3);
    line-height: 1.6;
  }

  /* 降级说明比推荐理由更弱一级：它是「数据缺失」的如实交代 */
  &__notes li {
    font-size: var(--nl-font-caption);
    color: var(--nl-text-3);
    line-height: 1.6;
  }

  /* 收藏开关（V3.9）：放在卡片底部右对齐，与分数区拉开，
     避免被读成「选他」—— 它是「加入常客名单」的开关。 */
  &__ops {
    display: flex;
    justify-content: flex-end;
    margin-top: var(--nl-space-2);
  }
}

/* 「只看常用」筛选行（V3.9）：与列表拉开一点，且不占处主导位置 */
.cand-filter {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--nl-space-2);
  margin-bottom: var(--nl-space-2);
}

.photos {
  margin-top: var(--nl-space-3);

  &__grid {
    display: grid;
    grid-template-columns: repeat(3, 1fr);
    gap: var(--nl-space-2);
    margin-top: var(--nl-space-2);

    img {
      width: 100%;
      aspect-ratio: 1;
      object-fit: cover;
      border-radius: 8px;
      border: 1px solid var(--nl-border);
    }
  }
}

.info {
  padding: 0;
  margin: 0;
  list-style: none;

  li {
    display: flex;
    gap: var(--nl-space-3);
    align-items: center;
    padding: var(--nl-space-3) 0;
    border-bottom: 1px solid var(--nl-divider);

    &:last-child {
      border-bottom: none;
    }

    > span:first-child {
      flex-shrink: 0;
      width: 96px;
      font-size: var(--nl-font-caption);
      color: var(--nl-text-2);
    }

    > span:last-child {
      flex: 1;
      font-size: var(--nl-font-body);
      color: var(--nl-text-1);
    }
  }

  &__addr {
    line-height: 1.5;
    color: var(--nl-text-2);
  }

  &__fee {
    background: var(--nl-primary-ghost);
    margin: 0 calc(var(--nl-space-3) * -1);
    padding-left: var(--nl-space-3);
    padding-right: var(--nl-space-3);
    border-radius: 8px;

    > span {
      color: var(--nl-text-1) !important;
      font-weight: 600;
    }
  }

  &__fee-val {
    font-size: var(--nl-font-h2);
    color: var(--nl-primary-text) !important;
  }
}

/* 我的评价（E4 评价公信力闭环） */
.review {
  &__head {
    display: flex;
    align-items: center;
    gap: $nl-space-3;
    margin-bottom: $nl-space-2;
  }

  &__score {
    font-weight: 600;
    color: var(--nl-primary-text);
    font-size: var(--nl-font-h3);
  }

  &__time {
    color: var(--nl-text-2);
    font-size: var(--nl-font-caption);
  }

  &__invalid {
    margin-left: auto;
  }

  &__content {
    color: var(--nl-text-1);
    line-height: 1.6;
    margin-bottom: $nl-space-2;
  }

  &__tags {
    display: flex;
    flex-wrap: wrap;
    gap: $nl-space-2;
    margin-bottom: $nl-space-3;
  }

  &__tag {
    padding: 2px 10px;
    background: var(--nl-primary-light);
    color: var(--nl-primary-text);
    border-radius: $nl-radius-pill;
    font-size: var(--nl-font-caption);
  }

  &__reply {
    margin-top: $nl-space-3;
    padding: $nl-space-3;
    background: var(--nl-bg);
    border-radius: $nl-radius-chip;
    border-left: 3px solid var(--nl-primary);
  }

  &__reply-label {
    font-size: var(--nl-font-caption);
    color: var(--nl-text-2);
    margin-bottom: $nl-space-1;
  }

  &__reply-body {
    color: var(--nl-text-1);
    line-height: 1.5;
  }
}

.logs {
  padding: 0;
  margin: 0;
  list-style: none;

  li {
    display: grid;
    grid-template-columns: auto 1fr;
    gap: 2px var(--nl-space-3);
    padding: var(--nl-space-2) 0;
    border-bottom: 1px dashed var(--nl-divider);

    &:last-child {
      border-bottom: none;
    }
  }

  &__time {
    font-size: var(--nl-font-caption);
    color: var(--nl-text-2);
    white-space: nowrap;
  }

  &__main {
    font-size: var(--nl-font-body);
    color: var(--nl-text-1);
  }

  &__remark {
    grid-column: 2;
  }
}

.actions {
  display: flex;
  gap: var(--nl-space-3);
  justify-content: center;
  padding: var(--nl-space-5) var(--nl-gutter);

  :deep(.el-button) {
    flex: 1;
  }
}
/* ---------- 履约记录（FE-01） ---------- */
.fulfil {
  &__summary {
    display: flex;
    gap: var(--nl-space-4);
    margin-bottom: var(--nl-space-3);
  }

  &__events {
    display: flex;
    flex-direction: column;
    gap: var(--nl-space-3);
    padding: 0;
    margin: 0;
    list-style: none;
  }

  &__event {
    display: flex;
    gap: var(--nl-space-2);
    align-items: flex-start;
  }

  /* 竖线 + 圆点用伪元素画，避免为一列时间线引入额外 DOM */
  &__dot {
    position: relative;
    flex-shrink: 0;
    width: 8px;
    height: 8px;
    margin-top: 6px;
    background: var(--nl-primary);
    border-radius: 50%;

    &::after {
      position: absolute;
      top: 10px;
      left: 3px;
      width: 2px;
      height: calc(100% + 14px);
      content: '';
      background: var(--nl-divider);
    }
  }

  &__event:last-child &__dot::after {
    content: none;
  }

  &__body {
    flex: 1;
    min-width: 0;
  }

  &__label {
    font-size: var(--nl-font-body);
    color: var(--nl-text-1);
  }
}

/* ---------- 检查准备须知（FE-01） ---------- */
.prep {
  display: flex;
  flex-direction: column;
  gap: var(--nl-space-4);
  padding: 0;
  margin: 0;
  list-style: none;

  &__item {
    padding-bottom: var(--nl-space-3);
    border-bottom: 1px solid var(--nl-divider);
  }

  &__item:last-child {
    padding-bottom: 0;
    border-bottom: 0;
  }

  &__name {
    font-size: var(--nl-font-h3);
    font-weight: 600;
    color: var(--nl-text-1);
  }

  &__req {
    margin-top: 4px;
    font-size: var(--nl-font-body);
    color: var(--nl-text-1);
  }

  /* 来源与免责声明：弱化但不省略 —— 截掉就是合规问题 */
  &__remark {
    margin: 6px 0 0;
    font-size: var(--nl-font-caption);
    line-height: 1.6;
    color: var(--nl-text-3);
  }
}
</style>
