import request from '@/utils/request'

/**
 * 陪诊订单接口
 * 对应文档：docs/api/03-order.md
 * 负责模块：M4 陪诊订单与状态机（后端 B / 前端 A）
 *
 * 状态机：待接单 → 已接单 → 服务中 → 已完成 → 已评价（禁止跳级、禁止回退）
 * 状态枚举与流转规则见后端 org.company.nianglin.constant.OrderStatus
 */

/** 下单（家属） */
export function createOrder(data) {
  return request({ url: '/order', method: 'post', data })
}

/** 我的订单列表：按当前登录角色自动区分（家属看自己的、陪诊员看接的） */
export function listMyOrders(params) {
  return request({ url: '/order', method: 'get', params })
}

/**
 * 待接单订单大厅（陪诊员）
 *
 * 可选 sortBy 白名单 V3.4 开放 RECOMMEND / DISTANCE / TIME_MATCH，
 * 缺省取后端配置 nianglin.fulfillment.hall-default-sort；
 * INCOME 本版仍不做（没有真实结算金额口径），非法值后端返回 400 且不静默降级为推荐序。
 *
 * 响应结构零变更：data 仍是 { total, page, size, pages, records }。
 * 排序一律由后端算 —— 前端不对已有数据自行重排，否则后端的五维口径会被作废。
 */
export function listOrderHall(params) {
  return request({ url: '/order/hall', method: 'get', params })
}

/**
 * 候选陪诊员推荐（V3.4 · T7）
 * 对应文档：docs/api/03-order.md §12
 *
 * 仅家属可查，且必须是自己下的单（越权后端返回 3004）。
 * 可选 limit（默认 10，上限 20）。
 *
 * ⚠️ 该端点只做「推荐」，**不产生任何订单状态变更** —— 接单权仍在陪诊员。
 *    响应里的 companionName 是脱敏姓名，页面直接展示，不要再自行处理。
 */
export function recommendCompanions(orderId, params) {
  return request({ url: `/order/${orderId}/recommend-companions`, method: 'get', params })
}

/**
 * 服务商品列表（ADR-0025）
 * 对应文档：docs/api/03-order.md §二·补二
 *
 * 一期 6 个 SKU：全程陪诊 / 半程陪同 / 短时陪诊 / 代取报告 / 代取药 / 代送资料。
 * `basePrice` / `offHoursExtra` 是**两位小数字符串**（不是 number）—— 直接展示，
 * 不要自己 `Number()` 再格式化，那会引入浮点误差。
 */
export function listServiceSku(params) {
  return request({ url: '/order/skus', method: 'get', params })
}

/**
 * 下单前报价（ADR-0025）
 * @param {{serviceSkuId:number, visitTime:string}} params
 *
 * ⚠️ 价格真源在后端。前端**不持有任何价格公式**（旧的 `estimateFee` 已删除）：
 *    6 个 SKU × 两个时段之后，镜像漂移会从「一个数字不对」变成「六套价格各自漂移」。
 */
export function quoteOrder(params) {
  return request({ url: '/order/quote', method: 'get', params })
}

/**
 * 接单大厅运营配置（ADR-0025 · D8）——「高额」筛选阈值
 *
 * 阈值原本写死在本页常量里；上了 SKU 之后同一金额在不同服务类型下含义完全不同，
 * 必须由后端给（可被管理端在线调整、热生效）。
 */
export function getHallConfig() {
  return request({ url: '/order/hall/config', method: 'get' })
}

/** 订单详情 */
export function getOrder(orderId) {
  return request({ url: `/order/${orderId}`, method: 'get' })
}

/**
 * 家属催单（V3.1 · T5）
 * 对应文档：docs/api/03-order.md §11
 *
 * 能否催单由 OrderVO.canUrge 决定，冷却期与次数上限一律在服务端判定，
 * 前端不做本地兜底。被拒（3008 不可催 / 3009 过于频繁）时由请求拦截器统一提示。
 */
export function urgeOrder(orderId, data) {
  return request({ url: `/order/${orderId}/urge`, method: 'post', data })
}

/** 取消订单（仅「待接单」状态，家属） */
export function cancelOrder(orderId, data) {
  return request({ url: `/order/${orderId}/cancel`, method: 'put', data })
}

/** 接单（陪诊员，乐观锁防超卖） */
export function acceptOrder(orderId) {
  return request({ url: `/order/${orderId}/accept`, method: 'post' })
}

/** 拒单（陪诊员，需填原因） */
export function rejectOrder(orderId, data) {
  return request({ url: `/order/${orderId}/reject`, method: 'post', data })
}

/** 开始服务：已接单 → 服务中（陪诊员） */
export function startService(orderId) {
  return request({ url: `/order/${orderId}/start`, method: 'post' })
}

/** 完成服务：服务中 → 已完成（陪诊员） */
export function completeService(orderId, data) {
  return request({ url: `/order/${orderId}/complete`, method: 'post', data })
}

/**
 * 履约详情（V3.1 · T4）：风险等级 + 等待时长 + 催单次数 + **完整事件流水**。
 *
 * 可见性与订单详情完全一致（下单家属 / 接单陪诊员 / 就诊老人 / 管理员，其余 3004）。
 * 事件流为空时后端返回空数组，不会给 null。
 *
 * ⚠️ 此前前端没有调用点，家属只能看到列表里的「风险等级」三个字，
 *    看不到「它是怎么变成这样的」—— 催了没催、谁操作的、多久没接（最终复盘 FE-01）。
 */
export function getOrderFulfillment(orderId) {
  return request({ url: `/order/${orderId}/fulfillment`, method: 'get' })
}

/** 状态流转时间线 */
export function getOrderTimeline(orderId) {
  return request({ url: `/order/${orderId}/timeline`, method: 'get' })
}

/** 费用明细汇总（ADR-0009）：{ items, advanceTotal, serviceTotal, total, hasItems, fallbackNotice } */
export function listFeeItems(orderId) {
  return request({ url: `/order/${orderId}/fee-items`, method: 'get' })
}

/** 录入费用明细（陪诊员记账）；amount 为字符串两位小数 */
export function createFeeItem(orderId, data) {
  return request({ url: `/order/${orderId}/fee-items`, method: 'post', data })
}
