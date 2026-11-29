/**
 * 路由表
 *
 * 设计约定（AGENTS.md / docs/design/design.md §1.4）：
 *   - meta.title          菜单与页面标题
 *   - meta.icon           Element Plus 图标组件名
 *   - meta.roles          允许访问的角色数组；不写表示所有已登录角色可访问
 *   - meta.public         true 表示无需登录
 *   - meta.elderlyHidden  老人模式下从菜单中隐藏（菜单精简，M11）
 *                         ⚠️ **仅后台侧栏消费这个 meta**（layouts/AdminLayout.vue）。
 *                            移动端底部 TabBar 是硬编码的（components/NlAppTabBar.vue），
 *                            **不读它** —— 新增带 elderlyHidden 的移动端路由不会自动隐藏，
 *                            需要自己在 TabBar 里排除。
 *   - meta.module         该页面归属的模块编号
 *   - meta.code           页面编号，如 M-04（与 docs/design/design.md §1.2/1.3 对齐）
 *   - meta.mobileOnly     true 表示仅适配手机形态；桌面形态下由 NlDesktopShell
 *                         整体替换为 NlMobileOnlyNotice（ADR-0008）
 *
 * 路由结构：
 *   /login /register /forget /legal/*          公开（M2；legal 对游客开放，
 *                                              产品主页 footer 直链，见 LANDING_PAGE）
 *   /                                          MobileLayout（4 角色共用；宽屏由
 *                                              view 内 isMobile 分支切到 NlDesktopShell，
 *                                              见 ADR-0007 的"形态与角色正交"）
 *     /elder /family /companion                各自的 Home + 业务页
 *   /admin                                     AdminLayout（桌面端）
 *     /dashboard /companion-audit ...          后台管理
 *   /error/403 /error/404                      错误页
 *   /landing/index.html                        产品主页（public/ 静态页，不在路由表；
 *                                              未登录访问 / 由守卫整页跳出）
 */

const MobileLayout = () => import('@/layouts/MobileLayout.vue')
const AdminLayout = () => import('@/layouts/AdminLayout.vue')

export const routes = [
  // ==================== 公开页 ====================
  {
    path: '/login',
    name: 'Login',
    component: () => import('@/views/login/index.vue'),
    meta: { title: '登录', public: true, elderlyHidden: true, code: 'M-01' }
  },
  {
    path: '/register',
    name: 'Register',
    component: () => import('@/views/login/register.vue'),
    meta: { title: '注册', public: true, elderlyHidden: true, code: 'M-02' }
  },
  {
    path: '/forget',
    name: 'Forget',
    component: () => import('@/views/login/forget.vue'),
    meta: { title: '找回密码', public: true, elderlyHidden: true, code: 'M-03' }
  },

  // ==================== 移动端（MobileLayout / 4 角色共用） ====================
  {
    // 刻意不写 redirect：根路径的归属要按登录态 + 角色决定，
    // 统一交给 router/index.js 的 beforeEach（未登录 → /login，已登录 → 角色主页）。
    // 若在这里写死 `redirect: '/login'`，路由重定向会先于守卫执行，
    // 导致登录成功后 `router.push('/')` 解析成「当前就在 /login」被判为重复导航，
    // 守卫里的 `to.path === '/'` 分支永远不会命中，用户会卡在登录页。
    path: '/',
    component: MobileLayout,
    children: [
      // ---------- M13 订单沟通 ----------
      // wide: true —— 聊天室是三栏（会话列表 / 聊天 / 订单信息面板），
      // 需要 NlDesktopShell 的 1440px 宽档；见 variables.scss
      // $nl-desktop-content-chat 的说明。
      {
        path: 'chat',
        name: 'ChatSessions',
        component: () => import('@/views/chat/session-list.vue'),
        meta: {
          title: '订单沟通',
          icon: 'ChatDotRound',
          roles: ['FAMILY', 'COMPANION'],
          module: 'M13',
          code: 'M-28',
          wide: true
        }
      },
      {
        path: 'chat/:orderId',
        name: 'ChatRoom',
        component: () => import('@/views/chat/room.vue'),
        meta: {
          title: '订单沟通',
          roles: ['FAMILY', 'COMPANION', 'ELDER'],
          module: 'M13',
          code: 'M-27',
          wide: true
        }
      },
      // ---------- 老人端 ELDER ----------
      {
        path: 'elder/home',
        name: 'ElderHome',
        component: () => import('@/views/elder/home.vue'),
        meta: {
          title: '银龄伴诊',
          icon: 'HomeFilled',
          roles: ['ELDER'],
          module: 'M11',
          code: 'M-04'
        }
      },
      {
        path: 'elder/medication',
        name: 'ElderMedication',
        component: () => import('@/views/elder/medication.vue'),
        meta: {
          title: '用药管理',
          icon: 'FirstAidKit',
          roles: ['ELDER'],
          module: 'M6',
          code: 'M-12'
        }
      },
      {
        path: 'elder/message',
        name: 'ElderMessage',
        component: () => import('@/views/companion/message.vue'),
        meta: {
          title: '消息',
          icon: 'Bell',
          roles: ['ELDER'],
          module: 'M8',
          mobileOnly: true,
          code: 'M-14'
        }
      },
      {
        // V3.2 老人健康协同中心 · 老人端
        // 老人只能看自己，所以这条路由不接受任何 elderId 入参（服务端从登录态取）。
        path: 'elder/health',
        name: 'ElderHealth',
        component: () => import('@/views/elder/health.vue'),
        meta: {
          title: '我的健康',
          icon: 'Compass',
          roles: ['ELDER'],
          module: 'M3',
          code: 'M-31'
        }
      },

      // ---------- 家属端 FAMILY ----------
      {
        path: 'family/home',
        name: 'FamilyHome',
        component: () => import('@/views/family/home.vue'),
        meta: {
          title: '家属工作台',
          icon: 'HomeFilled',
          roles: ['FAMILY'],
          module: 'M3',
          code: 'M-06'
        }
      },
      {
        path: 'family/elder',
        name: 'FamilyElderList',
        component: () => import('@/views/family/elder-list.vue'),
        meta: {
          title: '我的老人',
          icon: 'UserFilled',
          roles: ['FAMILY'],
          module: 'M3',
          code: 'M-19'
        }
      },
      {
        path: 'family/elder/bind',
        name: 'FamilyElderBind',
        component: () => import('@/views/family/elder-bind.vue'),
        meta: {
          title: '绑定老人',
          icon: 'Plus',
          roles: ['FAMILY'],
          module: 'M3',
          elderlyHidden: true,
          code: 'M-19'
        }
      },
      {
        // V3.2 老人健康协同中心 · 家属端首页（每位老人一栏摘要）
        path: 'family/health',
        name: 'FamilyHealth',
        component: () => import('@/views/family/health.vue'),
        meta: {
          title: '家庭健康',
          icon: 'TrendCharts',
          roles: ['FAMILY'],
          module: 'M3',
          code: 'M-29'
        }
      },
      {
        // V3.2 某位老人的健康中心（概览 + 用药汇总 + 健康时间线）
        path: 'family/elder/:id/health',
        name: 'FamilyElderHealth',
        component: () => import('@/views/family/elder-health.vue'),
        meta: {
          title: '健康中心',
          roles: ['FAMILY'],
          module: 'M3',
          elderlyHidden: true,
          code: 'M-30'
        }
      },
      {
        path: 'family/medication',
        name: 'FamilyMedication',
        component: () => import('@/views/family/medication.vue'),
        meta: {
          title: '用药管理',
          icon: 'FirstAidKit',
          roles: ['FAMILY'],
          module: 'M6',
          code: 'M-12'
        }
      },
      {
        // V3.7 家属智能助手（M14）
        // ⚠️ 仅 FAMILY：老人账号只读是项目硬规则，助手是家属代问的工具，
        //    不给老人开入口（服务端 @PreAuthorize 同样只放行 FAMILY）。
        // ⚠️ elderlyHidden：老人模式下隐藏该入口。
        path: 'family/assistant',
        name: 'FamilyAssistant',
        component: () => import('@/views/family/assistant.vue'),
        meta: {
          title: '智能助手',
          icon: 'ChatDotRound',
          roles: ['FAMILY'],
          module: 'M14',
          elderlyHidden: true,
          code: 'M-33'
        }
      },
      {
        path: 'family/message',
        name: 'FamilyMessage',
        component: () => import('@/views/companion/message.vue'),
        meta: { title: '消息', icon: 'Bell', roles: ['FAMILY'], module: 'M8', code: 'M-14' }
      },

      // 下单三步
      {
        path: 'family/order/step1',
        name: 'OrderStep1',
        component: () => import('@/views/family/order-step1.vue'),
        meta: {
          title: '选择就诊人',
          roles: ['FAMILY'],
          module: 'M4',
          elderlyHidden: true,
          code: 'M-07'
        }
      },
      {
        path: 'family/order/step2',
        name: 'OrderStep2',
        component: () => import('@/views/family/order-step2.vue'),
        meta: {
          title: '选择医院与时间',
          roles: ['FAMILY'],
          module: 'M4',
          elderlyHidden: true,
          code: 'M-08'
        }
      },
      {
        path: 'family/order/step3',
        name: 'OrderStep3',
        component: () => import('@/views/family/order-step3.vue'),
        meta: {
          title: '确认订单',
          roles: ['FAMILY'],
          module: 'M4',
          elderlyHidden: true,
          code: 'M-09'
        }
      },
      {
        path: 'family/order',
        name: 'FamilyOrderList',
        component: () => import('@/views/family/order-list.vue'),
        meta: { title: '我的订单', icon: 'Tickets', roles: ['FAMILY'], module: 'M4', code: 'M-15' }
      },
      {
        path: 'family/order/:id',
        name: 'FamilyOrderDetail',
        component: () => import('@/views/family/order-detail.vue'),
        meta: {
          title: '订单详情',
          roles: ['FAMILY'],
          module: 'M4',
          elderlyHidden: true,
          code: 'M-16'
        }
      },
      {
        path: 'family/order/:id/review',
        name: 'OrderReview',
        component: () => import('@/views/family/order-review.vue'),
        meta: {
          title: '评价订单',
          roles: ['FAMILY'],
          module: 'M7',
          elderlyHidden: true,
          code: 'M-17'
        }
      },
      {
        path: 'family/order/:id/complaint',
        name: 'OrderComplaint',
        component: () => import('@/views/family/order-complaint.vue'),
        meta: {
          title: '我要投诉',
          roles: ['FAMILY'],
          module: 'M7',
          elderlyHidden: true,
          code: 'M-18'
        }
      },

      // ---------- 陪诊员端 COMPANION ----------
      {
        // V3.3 陪诊员工作台：经营指标 / 趋势 / 服务画像 / 收入摘要
        // code 用 M-32（M-22 已被「我的 /profile」占用）
        path: 'companion/workbench',
        name: 'CompanionWorkbench',
        component: () => import('@/views/companion/workbench.vue'),
        meta: {
          title: '工作台',
          icon: 'DataBoard',
          roles: ['COMPANION'],
          module: 'M4',
          code: 'M-32'
        }
      },
      {
        path: 'companion/hall',
        name: 'CompanionHall',
        component: () => import('@/views/companion/hall.vue'),
        meta: {
          title: '接单大厅',
          icon: 'List',
          roles: ['COMPANION'],
          module: 'M4',
          code: 'M-10'
        }
      },
      {
        path: 'companion/entry',
        name: 'CompanionEntry',
        component: () => import('@/views/companion/entry.vue'),
        meta: {
          title: '资质入驻',
          icon: 'EditPen',
          roles: ['COMPANION'],
          module: 'M3',
          elderlyHidden: true,
          mobileOnly: true,
          code: 'M-20'
        }
      },
      {
        path: 'companion/execute/:id',
        name: 'CompanionExecute',
        component: () => import('@/views/companion/execute.vue'),
        meta: {
          title: '订单执行',
          roles: ['COMPANION'],
          module: 'M5',
          elderlyHidden: true,
          mobileOnly: true,
          code: 'M-11'
        }
      },
      {
        path: 'companion/order',
        name: 'CompanionOrderList',
        component: () => import('@/views/companion/order-list.vue'),
        meta: {
          title: '我的订单',
          icon: 'Tickets',
          roles: ['COMPANION'],
          module: 'M4',
          code: 'M-15'
        }
      },
      {
        path: 'companion/income',
        name: 'CompanionIncome',
        component: () => import('@/views/companion/income.vue'),
        meta: { title: '我的收入', icon: 'Money', roles: ['COMPANION'], module: 'M4', code: 'M-21' }
      },
      {
        path: 'companion/reviews',
        name: 'CompanionReviews',
        component: () => import('@/views/companion/reviews.vue'),
        meta: {
          title: '收到的评价',
          icon: 'StarFilled',
          roles: ['COMPANION'],
          module: 'M7',
          code: 'M-26'
        }
      },
      {
        path: 'companion/message',
        name: 'CompanionMessage',
        component: () => import('@/views/companion/message.vue'),
        meta: { title: '消息', icon: 'Bell', roles: ['COMPANION'], module: 'M8', code: 'M-14' }
      },
      {
        path: 'message/:id',
        name: 'MessageDetail',
        component: () => import('@/views/companion/message-detail.vue'),
        // 站内信详情只对业务角色开放；管理员通过 AdminLayout 的「投诉管理 / 订单管理」处理,
        // 不在此处暴露。AGENTS.md 2.8：鉴权不能只靠前端，必须在路由 meta 上声明。
        meta: { title: '消息详情', roles: ['ELDER', 'FAMILY', 'COMPANION'], module: 'M8', code: 'M-25' }
      },

      // ---------- 我的（4 角色共用） ----------
      {
        path: 'profile',
        name: 'Profile',
        component: () => import('@/views/profile/index.vue'),
        // mobileOnly：资料页是纯手机形态（手机号 / 退出登录 / 关于），
        // 桌面形态下由 NlDesktopShell 渲染 NlMobileOnlyNotice（ADR-0008）。
        // ⚠️ 该路由 roles 为空 = 所有已登录角色可访问，含 ADMIN ——
        //    桌面后台里若点到 /profile 会落到"请用手机"提示页，这是 ADR-0008 的既定取舍，
        //    但 ADMIN 的入口是 AdminLayout 顶栏下拉，正常路径不会到 /profile。
        meta: { title: '我的', icon: 'User', module: 'M2', mobileOnly: true, code: 'M-22' }
      },
      // ---------- 产品反馈（V6） ----------
      // 提交人只有家属 / 陪诊员：老人账号只读，且老人端交互刻意做减法，
      // 意见由家属代提（服务端 FeedbackController 的 @PreAuthorize 同样只放行这两个角色）。
      // elderlyHidden：老人模式下从后台侧栏隐藏（对齐其它二级页）。
      {
        path: 'feedback',
        name: 'ProductFeedback',
        component: () => import('@/views/feedback/index.vue'),
        meta: {
          title: '产品反馈',
          icon: 'ChatLineSquare',
          roles: ['FAMILY', 'COMPANION'],
          module: 'M2',
          elderlyHidden: true,
          code: 'M-34'
        }
      },

      // ---------- 静态说明页（由“我的”页进入；对游客公开） ----------
      // 服务协议 / 隐私政策面向业务角色，与 AGENTS.md 0.1 红线一致：
      //   0.1.1 不做诊断、不开药方  → privacy 页面已加免责声明
      //   0.1.3 一期不做在线支付 → service 页面明确"线上记账 + 线下结算"
      // 管理员不通过此路径查看，后台有自己的合规页脚。
      // meta.public：产品主页（landing）footer 直接链到这里，注册前应能读到协议，
      // 故游客可看；不设 roles / mobileOnly，桌面端同样渲染正文（阅读页天然自适应）。
      {
        path: 'legal/service',
        name: 'ServiceAgreement',
        component: () => import('@/views/legal/index.vue'),
        props: { type: 'service' },
        meta: { title: '服务协议', public: true, module: 'M2', code: 'M-23' }
      },
      {
        path: 'legal/privacy',
        name: 'PrivacyPolicy',
        component: () => import('@/views/legal/index.vue'),
        props: { type: 'privacy' },
        meta: { title: '隐私政策', public: true, module: 'M2', code: 'M-24' }
      }
    ]
  },

  // ==================== 管理后台（AdminLayout） ====================
  {
    path: '/admin',
    component: AdminLayout,
    redirect: '/admin/dashboard',
    meta: { roles: ['ADMIN'] },
    children: [
      {
        path: 'dashboard',
        name: 'AdminDashboard',
        component: () => import('@/views/admin/dashboard.vue'),
        meta: {
          title: '数据看板',
          icon: 'TrendCharts',
          roles: ['ADMIN'],
          module: 'M10',
          code: 'W-01'
        }
      },
      {
        path: 'companion-audit',
        name: 'AdminCompanionAudit',
        component: () => import('@/views/admin/companion-audit.vue'),
        meta: {
          title: '陪诊员资质审核',
          icon: 'Verified',
          roles: ['ADMIN'],
          module: 'M9',
          code: 'W-02'
        }
      },
      {
        path: 'order-dispute',
        name: 'AdminOrderDispute',
        component: () => import('@/views/admin/order-dispute.vue'),
        meta: {
          title: '订单纠纷仲裁',
          icon: 'ChatLineSquare',
          roles: ['ADMIN'],
          module: 'M9',
          code: 'W-03'
        }
      },
      {
        path: 'user',
        name: 'AdminUser',
        component: () => import('@/views/admin/user.vue'),
        meta: {
          title: '用户管理',
          icon: 'UserFilled',
          roles: ['ADMIN'],
          module: 'M9',
          code: 'W-04'
        }
      },
      {
        path: 'order',
        name: 'AdminOrder',
        component: () => import('@/views/admin/order.vue'),
        meta: { title: '订单管理', icon: 'Tickets', roles: ['ADMIN'], module: 'M9', code: 'W-05' }
      },
      {
        path: 'complaint',
        name: 'AdminComplaint',
        component: () => import('@/views/admin/complaint.vue'),
        meta: {
          title: '投诉管理',
          icon: 'WarningFilled',
          roles: ['ADMIN'],
          module: 'M9',
          code: 'W-06'
        }
      },
      {
        path: 'export',
        name: 'AdminExport',
        component: () => import('@/views/admin/export.vue'),
        meta: { title: '数据导出', icon: 'Download', roles: ['ADMIN'], module: 'M10', code: 'W-07' }
      },
      {
        path: 'oper-log',
        name: 'AdminOperLog',
        component: () => import('@/views/admin/oper-log.vue'),
        meta: { title: '操作日志', icon: 'Document', roles: ['ADMIN'], module: 'M9', code: 'W-08' }
      },
      {
        path: 'chat',
        name: 'AdminChatViewer',
        component: () => import('@/views/admin/chat-viewer.vue'),
        meta: { title: '沟通记录', icon: 'ChatDotRound', roles: ['ADMIN'], module: 'M13', code: 'W-09' }
      },
      {
        // V3.5 平台运营驾驶舱：概览 / 异常中心 / 趋势 / 平台健康度
        // code 沿用后台 W-xx 序号（W-01 ~ W-10 已占用）
        path: 'operations',
        name: 'AdminOperations',
        component: () => import('@/views/admin/operations.vue'),
        meta: {
          title: '运营驾驶舱',
          icon: 'Odometer',
          roles: ['ADMIN'],
          module: 'M10',
          code: 'W-11'
        }
      },
      {
        path: 'fulfillment',
        name: 'AdminFulfillment',
        component: () => import('@/views/admin/fulfillment.vue'),
        meta: {
          title: '履约风险',
          icon: 'AlarmClock',
          roles: ['ADMIN'],
          // 履约保障是 V3.1 新增模块，docs/plan/plan.md 的模块编号只到 M13；
          // 本页挂在管理后台（M9）名下，与同组的订单 / 投诉页保持一致
          module: 'M9',
          code: 'W-10'
        }
      },
      {
        // V4 · P2-1 结算闭环：按服务完成时间核对线下结算结果，核定结果写 admin_oper_log
        path: 'settlement',
        name: 'AdminSettlement',
        component: () => import('@/views/admin/settlement.vue'),
        meta: {
          title: '结算核对',
          icon: 'Money',
          roles: ['ADMIN'],
          module: 'M9',
          code: 'W-12'
        }
      },
      {
        // V4 · P2-3 运营参数可调化：只开放 4 个运营阈值，改完即生效并写 admin_oper_log
        path: 'operation-param',
        name: 'AdminOperationParam',
        component: () => import('@/views/admin/operation-param.vue'),
        meta: {
          title: '参数配置',
          icon: 'Setting',
          roles: ['ADMIN'],
          module: 'M9',
          code: 'W-13'
        }
      },
      {
        // E4 评价巡查：管理员主动巡查评价并发起「有效 → 无效」单向裁定。
        // 独立端点（GET /api/admin/review）而不是复用公开的陪诊员评价列表 ——
        // 后者硬编码只返回有效评价，被裁定无效的那些就再也看不见了。
        path: 'review-audit',
        name: 'AdminReviewAudit',
        component: () => import('@/views/admin/review-audit.vue'),
        meta: {
          title: '评价巡查',
          icon: 'Star',
          roles: ['ADMIN'],
          module: 'M9',
          code: 'W-14'
        }
      },
      {
        // V6 产品反馈：用户提的产品建议（与订单无关），管理员按四态状态机处理。
        // 与「投诉管理」分成两页：投诉是当事人纠纷（会涉及违规计数与订单关系），
        // 反馈是产品意见（无当事人、无订单），合并会让两边的口径都变形。
        path: 'feedback',
        name: 'AdminFeedback',
        component: () => import('@/views/admin/feedback.vue'),
        meta: {
          title: '产品反馈',
          icon: 'ChatLineSquare',
          roles: ['ADMIN'],
          module: 'M9',
          code: 'W-15'
        }
      }
    ]
  },

  // ==================== 错误页 ====================
  {
    path: '/error/403',
    name: 'Forbidden',
    component: () => import('@/views/error/403.vue'),
    meta: { title: '无权限', public: true, elderlyHidden: true }
  },
  {
    path: '/error/404',
    name: 'NotFound',
    component: () => import('@/views/error/404.vue'),
    meta: { title: '页面不存在', public: true, elderlyHidden: true }
  },

  // ==================== 兜底 ====================
  {
    path: '/:pathMatch(.*)*',
    redirect: '/error/404'
  }
]

export default routes
