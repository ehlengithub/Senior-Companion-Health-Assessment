/**
 * 测试用常量：种子 id / 路由 / 文案红线。
 *
 * 出处：docs/agents/FRONTEND_CONTRACT.md §10.8（已连库核对）
 * ⚠️ 这是 2026-09-16 的快照。若断言与实测不符，先回库核对，不要随手放宽断言。
 */

/** 订单状态机 */
export const ORDER_STATUS = {
  PENDING: 'PENDING',
  ACCEPTED: 'ACCEPTED',
  IN_SERVICE: 'IN_SERVICE',
  COMPLETED: 'COMPLETED',
  REVIEWED: 'REVIEWED',
  CANCELLED: 'CANCELLED'
}

/** 打卡节点顺序（M5）；节点不可回退，可跳过 */
export const CHECKIN_NODES = ['DEPART', 'ARRIVE', 'IN_CONSULT', 'TAKE_MEDICINE', 'LEAVE', 'FINISH']

/** 关键种子 id */
export const SEED = {
  // 老人档案
  elderProfileBound: 401, // 张德海，绑定 fam001（user_id 201 = elder001）
  elderProfileUnbound: 431, // UNBOUND 边界样本
  elderProfileOtherFamily: 402, // 李桂英，绑定 fam002（user_id 102）—— fam001 无权访问
  // 订单
  orderPending: 1001, // fam001 名下，PENDING
  orderReviewed: 1031, // fam001 名下，REVIEWED
  orderCompleted: 1019, // fam019 名下，COMPLETED（评价 happy path）
  orderAccepted: 1007, // comp007 名下，ACCEPTED（执行页）
  hallPendingPool: [1001, 1002, 1003, 1004, 1005, 1006], // 待接单样本池（6 条）
  // 用药
  medicationTask: 20002,
  medicationPlan: 10001,
  // 陪诊员资料（业务键是 user_id）
  companionProfileUser: 301,
  companionProfilePendingUser: 325
}

// ⚠️ 这里**故意不再提供**「该显示几条」的绝对条数常量。
//    E2E 报告 §F-04 实测：库相对种子已被历史写路径污染 —— internal_message 72→4423、
//    fam001 名下订单 2→3、comp001 大厅待接单 6→0。绝对条数会把**环境债伪装成代码缺陷**
//    （或反过来让断言静默失真），因此断言一律改为**不变量**，例如：
//      · 大厅返回项 status 全为 PENDING
//      · 列表「含」种子单 1001 且其 status === PENDING
//    需要新不变量时请写进用例内并注明理由，不要再引入全局绝对条数。
//    出处：reports/playwright/e2e-report.md §F-04、docs/agents/FRONTEND_CONTRACT.md §10.8

/** 前端路由（与 frontend/src/router/routes.js 一一对应） */
export const ROUTES = {
  login: '/login',
  register: '/register',
  forget: '/forget',
  /** 产品主页（landing，public/ 静态页、不在路由表）；游客访问 / 由守卫整页跳到这里 */
  landing: '/landing/index.html',
  /** 服务协议 / 隐私政策（meta.public：landing footer 直链，游客可读） */
  legalService: '/legal/service',
  legalPrivacy: '/legal/privacy',
  profile: '/profile',
  elderHome: '/elder/home',
  elderMedication: '/elder/medication',
  elderMessage: '/elder/message',
  familyHome: '/family/home',
  familyElder: '/family/elder',
  familyElderBind: '/family/elder/bind',
  familyMedication: '/family/medication',
  familyMessage: '/family/message',
  familyOrder: '/family/order',
  /** V3.2 家庭健康协同首页（每位老人一栏摘要） */
  familyHealth: '/family/health',
  /** V3.2 某位老人的健康中心（概览 + 用药汇总 + 健康时间线） */
  familyElderHealth: (id) => `/family/elder/${id}/health`,
  /** V3.2 老人端健康中心（只看自己） */
  elderHealth: '/elder/health',
  orderStep1: '/family/order/step1',
  orderStep2: '/family/order/step2',
  orderStep3: '/family/order/step3',
  companionHall: '/companion/hall',
  companionEntry: '/companion/entry',
  companionOrder: '/companion/order',
  companionIncome: '/companion/income',
  /** V3.3 陪诊员工作台（经营指标 / 趋势 / 服务画像 / 收入摘要） */
  companionWorkbench: '/companion/workbench',
  /** V3.4 智能调度：家属订单详情（待接单订单 1001，页面会展示候选陪诊员推荐） */
  familyOrderDetailPending: () => `/family/order/${SEED.orderPending}`,
  companionMessage: '/companion/message',
  /** 陪诊员「收到的评价」（M-26） */
  companionReviews: '/companion/reviews',
  companionExecute: (id) => `/companion/execute/${id}`,
  familyOrderDetail: (id) => `/family/order/${id}`,
  orderReview: (id) => `/family/order/${id}/review`,
  orderComplaint: (id) => `/family/order/${id}/complaint`,
  adminDashboard: '/admin/dashboard',
  adminCompanionAudit: '/admin/companion-audit',
  adminOrderDispute: '/admin/order-dispute',
  adminUser: '/admin/user',
  adminOrder: '/admin/order',
  adminComplaint: '/admin/complaint',
  adminExport: '/admin/export',
  adminOperLog: '/admin/oper-log',
  /** V3.1 履约风险中心（W-10） */
  adminFulfillment: '/admin/fulfillment',
  /** V3.5 平台运营驾驶舱（W-11） */
  adminOperations: '/admin/operations',
  chatSessions: '/chat',
  chatRoom: (orderId) => `/chat/${orderId}`,
  adminChatViewer: '/admin/chat',
  /** V3.7 家属智能助手（M14）：只对 FAMILY 开放 */
  assistant: '/family/assistant',
  error403: '/error/403',
  error404: '/error/404'
}

/** 仅手机形态的路由（≥768px 由 NlDesktopShell 渲染 NlMobileOnlyNotice） */
export const MOBILE_ONLY_ROUTES = ['/profile', '/companion/entry']

/** 合规红线文案 —— 药品字典 / 全站都不允许出现 */
export const FORBIDDEN_MEDICAL_PHRASES = ['建议服用', '推荐剂量', '诊断为', '可能是']

/**
 * V3.4 大厅排序维度白名单（与后端一致）。
 *
 * ⚠️ INCOME **不在**其中 —— 本版没有真实结算金额口径，后端对 INCOME 仍返回 400。
 *    前端不提供该选项，E2E 也不把它当成可用维度。
 */
export const HALL_SORT_BY = ['RECOMMEND', 'DISTANCE', 'TIME_MATCH']

/**
 * V3.4 候选推荐端点的路径（家属端）。
 * 单独列出来是因为它是**新增端点**，越权矩阵要用它逐个账号打。
 */
export const RECOMMEND_COMPANIONS_PATH = (orderId) => `/order/${orderId}/recommend-companions`
