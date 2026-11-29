/**
 * NlStatusChip 单测（scope → tone / 文案 映射）
 *
 * 这个组件是全站**唯一**的状态色真源：《设计定位》§2.3 要求
 * 「同一个『已完成』在订单、用药、消息三处必然同色」，靠的就是这里的映射表。
 *
 * 为什么要给映射表写单测（它本来没有）：
 *
 *   1. **映射表是行为，改了没人拦。** 本分支把 order.PENDING 从 warning 改成 neutral、
 *      order.REVIEWED 从 neutral 改成 success —— 这是**行为变更**（页面上芯片颜色变了），
 *      但组件不抛错、不打警告，所有测试照样绿。没有这张表，任何人都能随手改一档颜色。
 *
 *   2. **键名错字是静默故障。** 映射表查不到键时**不报错**，而是落到兜底分支
 *      （中性 + 裸枚举名）。本分支的 fulfillment scope 就犯过这个错：
 *      写了后端 FulfillmentRisk 枚举里**根本不存在**的 WATCH，又漏了真实存在的 URGENT ——
 *      后端真发 URGENT 时芯片显示成中性裸枚举名，恰好在最该报警的那一档不报警。
 *      这类错只有「键集合逐一对照」才抓得到，肉眼扫不出来。
 *
 * 断言方式：挂载组件读它渲染出来的 `nl-chip--{tone}` class 与文字，
 * 而不是去读组件内部的 SCOPES —— 内部常量没有导出，测渲染结果才是真正的行为。
 */
import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import NlStatusChip from '@/components/NlStatusChip.vue'

/**
 * 渲染一个 chip，返回它的 tone class 与文字。
 *
 * @param {object} props 组件 props
 * @returns {{tone: string, text: string, iconCount: number}}
 */
function renderChip(props) {
  const wrapper = mount(NlStatusChip, { props })
  const cls = wrapper.classes()
  const toneCls = cls.find((c) => c.startsWith('nl-chip--'))
  return {
    tone: toneCls ? toneCls.replace('nl-chip--', '') : '',
    text: wrapper.text().trim(),
    iconCount: wrapper.findAll('svg').length
  }
}

/**
 * 映射表全集：scope → status → [tone, 文案]。
 *
 * 这张表是本测试的**断言基准**，不是从组件里读出来的（组件没导出）——
 * 所以它同时是一份「设计意图的书面化」：谁改了组件里的映射，这里就会红。
 */
const EXPECTED = {
  // 订单（OrderStatus）
  order: {
    PENDING: ['neutral', '待接单'],
    ACCEPTED: ['info', '已接单'],
    IN_SERVICE: ['info', '服务中'],
    COMPLETED: ['success', '已完成'],
    REVIEWED: ['success', '已评价'],
    CANCELLED: ['danger', '已取消']
  },
  // 陪诊员资质（AuditStatus）
  audit: {
    PENDING: ['warning', '待审核'],
    APPROVED: ['success', '已通过'],
    REJECTED: ['danger', '已驳回']
  },
  // 投诉（ComplaintStatus）
  complaint: {
    PENDING: ['warning', '待处理'],
    PROCESSING: ['info', '处理中'],
    RESOLVED: ['success', '已结案'],
    REJECTED: ['danger', '已驳回']
  },
  // 产品反馈（FeedbackStatus）—— 终态措辞与投诉不同，别合并
  feedback: {
    PENDING: ['warning', '待处理'],
    PROCESSING: ['info', '处理中'],
    RESOLVED: ['success', '已采纳'],
    REJECTED: ['neutral', '未采纳']
  },
  // 服药任务（MedicationTaskStatus）
  task: {
    PENDING: ['neutral', '待服'],
    TAKEN: ['success', '已服'],
    MISSED: ['danger', '漏服']
  },
  // 用药计划（MedicationPlanStatus）
  plan: {
    ACTIVE: ['success', '进行中'],
    DISABLED: ['neutral', '已停用']
  },
  // 账号状态（AccountStatus）
  user: {
    NORMAL: ['success', '正常'],
    DISABLED: ['danger', '已封禁']
  },
  // 老人绑定状态（BindStatus）
  bind: {
    BOUND: ['success', '已绑定'],
    UNBOUND: ['warning', '未绑定']
  },
  // 结算状态（PaymentStatus）
  payment: {
    UNPAID: ['warning', '未结算'],
    SETTLED: ['success', '已结算']
  },
  // 履约风险（FulfillmentRisk）—— 键名必须与后端枚举逐字一致
  fulfillment: {
    NORMAL: ['success', '正常等待'],
    WARNING: ['warning', '等待时间较长'],
    URGENT: ['danger', '履约风险较高'],
    MANUAL_REQUIRED: ['danger', '需要人工介入']
  }
}

describe('NlStatusChip · scope → tone / 文案 映射', () => {
  Object.entries(EXPECTED).forEach(([scope, table]) => {
    describe(`scope=${scope}`, () => {
      Object.entries(table).forEach(([status, [tone, text]]) => {
        it(`${status} → ${tone} / ${text}`, () => {
          const r = renderChip({ scope, status })
          expect(r.tone).toBe(tone)
          expect(r.text).toBe(text)
        })
      })
    })
  })
})

describe('NlStatusChip · 兜底行为', () => {
  it('未识别的 status 落到中性 + 裸枚举名（不报错、不显示别的模块的文案）', () => {
    const r = renderChip({ scope: 'order', status: 'NOT_A_STATUS' })
    expect(r.tone).toBe('neutral')
    expect(r.text).toBe('NOT_A_STATUS')
  })

  it('未识别的 status 不回退到 order 表（否则别的模块的 PENDING 会显示成「待接单」）', () => {
    // 投诉域里未识别的值若回退到 order 表，会显示「待接单」——那是在说另一个模块的事
    const r = renderChip({ scope: 'complaint', status: 'WHATEVER' })
    expect(r.text).not.toBe('待接单')
    expect(r.text).toBe('WHATEVER')
  })

  it('显式 text 覆盖映射表文案（后端下发的 *Label 优先）', () => {
    const r = renderChip({ scope: 'order', status: 'PENDING', text: '待接单（已有 3 人在看）' })
    expect(r.text).toBe('待接单（已有 3 人在看）')
    // tone 不受 text 影响
    expect(r.tone).toBe('neutral')
  })

  it('显式 tone 覆盖映射表配色', () => {
    const r = renderChip({ scope: 'order', status: 'PENDING', tone: 'warning' })
    expect(r.tone).toBe('warning')
  })
})

describe('NlStatusChip · 图标通道（§2.3「颜色 + 图标 + 文字」三者至少两者）', () => {
  it('默认带前置状态图标', () => {
    const r = renderChip({ scope: 'order', status: 'COMPLETED' })
    expect(r.iconCount).toBe(1)
  })

  it('icon=false 时只剩「颜色 + 文字」两通道（仍满足规范下限）', () => {
    const r = renderChip({ scope: 'order', status: 'COMPLETED', icon: false })
    expect(r.iconCount).toBe(0)
    expect(r.tone).toBe('success')
    expect(r.text).toBe('已完成')
  })

  it('dot=true 时用圆点替代图标（兼容旧调用）', () => {
    const wrapper = mount(NlStatusChip, {
      props: { scope: 'order', status: 'IN_SERVICE', dot: true }
    })
    expect(wrapper.findAll('svg').length).toBe(0)
    expect(wrapper.find('.nl-chip__dot').exists()).toBe(true)
  })
})

describe('NlStatusChip · 状态语义分组（§2.3 六档）', () => {
  /**
   * 收集某个 scope 下所有状态实际用到的 tone 集合。
   * @param {string} scope
   * @returns {string[]}
   */
  function tonesOf(scope) {
    return Object.keys(EXPECTED[scope]).map((status) => renderChip({ scope, status }).tone)
  }

  it('order 域的「进行中」两态同色（ACCEPTED 与 IN_SERVICE 都是 info）', () => {
    const tones = tonesOf('order')
    expect(tones.filter((t) => t === 'info').length).toBe(2)
  })

  it('order 域的待处理 / 已完成 / 异常三态互不同色', () => {
    expect(renderChip({ scope: 'order', status: 'PENDING' }).tone).not.toBe(
      renderChip({ scope: 'order', status: 'COMPLETED' }).tone
    )
    expect(renderChip({ scope: 'order', status: 'COMPLETED' }).tone).not.toBe(
      renderChip({ scope: 'order', status: 'CANCELLED' }).tone
    )
  })

  it('漏服（MISSED）是 danger —— 漏服三级触达的第一档必须最显眼', () => {
    expect(renderChip({ scope: 'task', status: 'MISSED' }).tone).toBe('danger')
  })

  it('投诉与反馈的同名字段不同色不同文案（两个模块语义不同，不能共用一张表）', () => {
    expect(renderChip({ scope: 'complaint', status: 'RESOLVED' }).text).toBe('已结案')
    expect(renderChip({ scope: 'feedback', status: 'RESOLVED' }).text).toBe('已采纳')
    // REJECTED 在投诉域是 danger，在反馈域是 neutral（未采纳 ≠ 被驳回）
    expect(renderChip({ scope: 'complaint', status: 'REJECTED' }).tone).toBe('danger')
    expect(renderChip({ scope: 'feedback', status: 'REJECTED' }).tone).toBe('neutral')
  })
})
