/**
 * 界面文案的唯一出处（订单状态 / 打卡节点 / 履约风险 / 人员属性）。
 *
 * ## 为什么需要它
 *
 * 每个页面原先各写一份「待接单」：`NlStatusChip` 一份、两个 order-list 各一份、
 * 两个 admin 页各一份、`order-detail` 的时间轴一份、`elder/home` 一句裸字符串。
 * 同一个节点 `ARRIVE` 在三处分别叫「到院」「到达医院」「已到达医院」。
 * 改词要改 6 处，而没有任何测试会红。
 *
 * ## 与 `NlStatusChip.vue` 的分工
 *
 * `NlStatusChip` 内部那张 `SCOPES` 表**不迁走**：它是「枚举 → 色调令牌」的映射，
 * 而 `tools/ai_flow/gate_check.py` 的状态色表门禁直接解析它，
 * 与 `docs/design/design.md` §2.2 逐行比对。那张表是色调的唯一真源。
 *
 * 本模块管的是**散落在视图里的文字**：下拉选项、tab 文案、时间轴标题、
 * 打卡节点措辞、脱敏判定 —— 这些原先各写一遍且无处可测。
 *
 * ## 本模块的契约
 *
 * 1. **后端优先**：接口一般都下发了 `statusLabel`，那是带场景的文案，
 *    永远用它；本模块只在后端没给时兜底，保证页面不出现 `IN_SERVICE` 裸枚举名。
 * 2. **场景是入参不是判断**：打卡节点在「陪诊员打卡页」与「家属时间轴」上
 *    确实措辞不同（「到达医院」vs「已到达医院」），所以由调用方指定场景，
 *    而不是让两边各留一份表。
 *
 * @see ./format.js 里的枚举表（真正的文字数据源）
 */
import {
  ORDER_STATUS_TEXT,
  CHECKIN_NODE_TEXT,
  CHECKIN_NODE_ORDER,
  PAYMENT_STATUS_TEXT,
  MEAL_RELATION_TEXT,
  GENDER_TEXT,
  MOBILITY_TEXT,
  RELATION_TEXT
} from './format'

/** 文案场景：同一份枚举在不同页面上措辞不同时由调用方指定 */
export const TEXT_SCENE = {
  /** 通用：短词（「到院」） */
  DEFAULT: 'DEFAULT',
  /** 陪诊员打卡页：动作视角（「到达医院」） */
  COMPANION_ACTION: 'COMPANION_ACTION',
  /** 家属时间轴：既成事实（「已到达医院」） */
  FAMILY_TIMELINE: 'FAMILY_TIMELINE',
  /** 列表 tab / 后台筛选项：最短（「待接单」） */
  FILTER: 'FILTER'
}

/**
 * 打卡节点在一部分场景下的措辞覆盖。
 *
 * 只描述**与默认表不同**的那些，默认表仍是 `format.js` 的 `CHECKIN_NODE_TEXT`。
 * 这样新增一个节点时，不改这里也能在所有场景下显示出默认文案。
 */
const NODE_SCENE_OVERRIDES = {
  [TEXT_SCENE.COMPANION_ACTION]: {
    DEPART: '出发',
    ARRIVE: '到达医院',
    LEAVE: '离开医院',
    FINISH: '完成服务'
  },
  [TEXT_SCENE.FAMILY_TIMELINE]: {
    DEPART: '陪诊员已出发',
    ARRIVE: '已到达医院',
    IN_CONSULT: '就诊中',
    LEAVE: '已离开医院',
    FINISH: '陪诊结束'
  }
}

/**
 * 代办类（ADR-0025）的节点措辞：没有「医院」这个地点。
 *
 * 「到达医院」对代取药是错的 —— 他去的是药房。后端在 `ProgressVO.serviceType`
 * 里下发了 SKU 编码，前端据此覆盖文案。
 */
const NODE_SERVICE_OVERRIDES = {
  PICKUP_REPORT: { ARRIVE: '到达检验楼', LEAVE: '离开检验楼' },
  PICKUP_MEDICINE: { ARRIVE: '到达药房', LEAVE: '离开药房' },
  DELIVER_DOC: { ARRIVE: '到达送达地点', LEAVE: '离开送达地点' }
}

/** 需要「到达某地」语义的代办类 SKU（只有它们才改 ARRIVE / LEAVE 的措辞） */
const ERRAND_SKUS = new Set(Object.keys(NODE_SERVICE_OVERRIDES))

/**
 * 订单状态文案。
 *
 * @param {string} [status] 枚举名
 * @param {string} [backendLabel] 后端下发的 statusLabel（优先）
 * @returns {string}
 */
export function orderStatusText(status, backendLabel) {
  if (backendLabel) return backendLabel
  return ORDER_STATUS_TEXT[status] || status || ''
}

/**
 * 打卡节点文案。
 *
 * @param {string} [node] 节点枚举名
 * @param {{scene?: string, serviceType?: string, backendLabel?: string}} [options]
 * @returns {string}
 */
export function checkinNodeText(node, options = {}) {
  const { scene = TEXT_SCENE.DEFAULT, serviceType, backendLabel } = options
  if (backendLabel) return backendLabel
  if (!node) return ''

  // 代办类的地点措辞优先于场景措辞：「到达医院」在代取药单上是错的
  if (serviceType && ERRAND_SKUS.has(serviceType)) {
    const override = NODE_SERVICE_OVERRIDES[serviceType][node]
    if (override) return override
  }
  const sceneOverride = NODE_SCENE_OVERRIDES[scene]
  if (sceneOverride && sceneOverride[node]) return sceneOverride[node]
  return CHECKIN_NODE_TEXT[node] || node
}

/** 结算状态文案 */
export function paymentStatusText(status, backendLabel) {
  if (backendLabel) return backendLabel
  return PAYMENT_STATUS_TEXT[status] || status || ''
}

/** 用餐关系文案（饭前 / 饭后 / 不限） */
export function mealRelationText(relation, backendLabel) {
  if (backendLabel) return backendLabel
  return MEAL_RELATION_TEXT[relation] || relation || ''
}

/** 性别文案 */
export function genderText(gender, backendLabel) {
  if (backendLabel) return backendLabel
  return GENDER_TEXT[gender] || gender || ''
}

/** 行动能力文案 */
export function mobilityText(mobility, backendLabel) {
  if (backendLabel) return backendLabel
  return MOBILITY_TEXT[mobility] || mobility || ''
}

/** 与老人的关系文案 */
export function relationText(relation, backendLabel) {
  if (backendLabel) return backendLabel
  return RELATION_TEXT[relation] || relation || ''
}

/**
 * 订单状态下拉 / tab 的选项（有顺序的列表，不是查词）。
 *
 * 原先两个 order-list 与两个 admin 页各写一份 `[{ key, label }]`，
 * 顺序与文案分散在四张表里。
 *
 * @returns {Array<{key: string, label: string}>}
 */
export const ORDER_STATUS_OPTIONS = Object.entries(ORDER_STATUS_TEXT).map(([key, label]) => ({
  key,
  label
}))

/**
 * 打卡节点的顺序数组与文案表（时间轴、节点清单共用）。
 *
 * @returns {Array<{key: string, label: string}>}
 */
export const CHECKIN_NODE_OPTIONS = CHECKIN_NODE_ORDER.map((key) => ({
  key,
  label: CHECKIN_NODE_TEXT[key] || key
}))

/**
 * 字段是否已被后端脱敏。
 *
 * 这是**合规规则**而不是视图细节（`docs/agents/business-rules.md` §4.6）：
 * 脱敏过的字段不能再当原文用 —— 比如不能在已脱敏的姓名上再叠一次脱敏，
 * 也不能把它送去按姓名检索。原先这句判断内联在 `elder-list.vue` 里，
 * 是视图里唯一一处承载合规语义的代码。
 *
 * @param {string} [value]
 * @returns {boolean}
 */
export function isMasked(value) {
  return typeof value === 'string' && value.includes('*')
}

/**
 * 不在已脱敏值上重复脱敏。
 *
 * @param {string} [value] 已脱敏原值
 * @param {(raw: string) => string} maskFn 脱敏函数
 * @returns {string} 已脱敏的保持原样，未脱敏的交给 maskFn
 */
export function maskUnlessMasked(value, maskFn) {
  if (!value) return value
  if (isMasked(value)) return value
  return maskFn(value)
}
