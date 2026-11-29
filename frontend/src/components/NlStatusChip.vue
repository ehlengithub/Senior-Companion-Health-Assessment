<script setup>
/**
 * NlStatusChip · 业务状态 Chip（《设计定位》v1.0 §5.1 / §2.3）
 *
 * 规格：高 24 / 圆角 8 / 字号 13 / 浅底 + 状态色文字 + **前置小图标**。
 *
 * 颜色一律走 §2.3 的六档状态令牌（--nl-state-*），因此同一个「已完成」在
 * 订单、用药、消息三处必然同色 —— 规范要求的三处一致靠令牌保证，不靠人记。
 *
 * ⚠️ 为什么要 `scope`
 *   后端多个模块共用同一个枚举名，但中文含义完全不同：
 *     PENDING → 订单「待接单」 / 资质「待审核」 / 投诉「待处理」 / 服药「待服」
 *     REJECTED → 资质「已驳回」 / 投诉「已驳回」
 *   只按 status 查一张扁平表，必然有一处显示错文案。所以按模块分表，
 *   `scope` 缺省为 'order' 以兼容既有调用。
 *
 * ⚠️ 为什么默认带图标（§2.3 / §8）
 *   规范硬约束：「状态必须『颜色 + 图标 + 文字』三者至少两者」。文字恒在，
 *   颜色因色盲/弱视觉不可靠，所以图标是真正的第二通道。`icon` 可关，
 *   仅用于空间极窄的位置（如表格单元格），关掉后仍有颜色 + 文字两通道。
 *
 * 用法：
 *   <NlStatusChip status="PENDING" />                    订单待接单（默认 scope）
 *   <NlStatusChip scope="audit" status="PENDING" />      资质待审核
 *   <NlStatusChip scope="task" status="TAKEN" />         服药已服
 *   <NlStatusChip scope="complaint" status="RESOLVED" /> 投诉已结案
 *   <NlStatusChip scope="feedback" status="RESOLVED" />  反馈已采纳
 *   <NlStatusChip scope="user" status="NORMAL" />        账号正常
 *   <NlStatusChip :icon="false" status="COMPLETED" />    紧凑模式（表格内）
 *   <NlStatusChip text="自定义" tone="warning" />        自定义文本
 */
import { computed } from 'vue'
import { TONES_CHIP, oneOf } from './nlEnumProps'

const props = defineProps({
  /** 业务枚举值，自动映射颜色 */
  status: { type: String, default: '' },
  /**
   * 模块域：order / audit / complaint / feedback / task / plan / user / bind / payment / fulfillment
   *
   * `fulfillment` 是本分支新增（履约风险：NORMAL / WATCH / MANUAL_REQUIRED），
   * 其余沿用 main 的列表。
   */
  scope: {
    type: String,
    default: 'order',
    validator: oneOf([
      'order', 'audit', 'complaint', 'feedback', 'task', 'plan', 'user', 'bind', 'payment',
      'fulfillment'
    ])
  },
  /** 自定义文本（status 未识别或想覆盖时使用） */
  text: { type: String, default: '' },
  /** 强制 tone：success / warning / danger / info / purple / neutral（空串 = 自动映射） */
  tone: {
    type: String,
    default: '',
    validator: oneOf(TONES_CHIP, true)
  },
  /** 前置状态图标（默认开；表格等极窄位置可关） */
  icon: { type: Boolean, default: true },
  /** 兼容旧调用：圆点形态（与图标互斥，优先级低于 icon=false） */
  dot: { type: Boolean, default: false }
})

/** 模块域 → 枚举映射。同一枚举名在不同域下的 tone 也可能不同（如 PENDING） */
const SCOPES = {
  // 订单（OrderStatus）—— 按 §2.3 归到六档状态语义
  order: {
    PENDING: { tone: 'neutral', text: '待接单' }, // 待处理
    ACCEPTED: { tone: 'info', text: '已接单' }, // 进行中（尚未开始服务）
    IN_SERVICE: { tone: 'info', text: '服务中' }, // 进行中
    COMPLETED: { tone: 'success', text: '已完成' },
    REVIEWED: { tone: 'success', text: '已评价' },
    CANCELLED: { tone: 'danger', text: '已取消' }
  },
  // 陪诊员资质（AuditStatus）
  audit: {
    PENDING: { tone: 'warning', text: '待审核' },
    APPROVED: { tone: 'success', text: '已通过' },
    REJECTED: { tone: 'danger', text: '已驳回' }
  },
  // 投诉（ComplaintStatus）—— 注意是 RESOLVED 不是 CLOSED
  complaint: {
    PENDING: { tone: 'warning', text: '待处理' },
    PROCESSING: { tone: 'info', text: '处理中' },
    RESOLVED: { tone: 'success', text: '已结案' },
    REJECTED: { tone: 'danger', text: '已驳回' }
  },
  /**
   * 产品反馈（FeedbackStatus，V6）
   *
   * 与投诉同构的四态，但中文口径不同：产品反馈的终态是「已采纳 / 未采纳」，
   * 不是「已结案 / 已驳回」—— 后者是纠纷仲裁的措辞，用在这里会让用户
   * 以为自己在被审判。别把这两张表合并。
   */
  feedback: {
    PENDING: { tone: 'warning', text: '待处理' },
    PROCESSING: { tone: 'info', text: '处理中' },
    RESOLVED: { tone: 'success', text: '已采纳' },
    REJECTED: { tone: 'neutral', text: '未采纳' }
  },
  // 服药任务（MedicationTaskStatus）—— 漏服三级走 danger
  task: {
    PENDING: { tone: 'neutral', text: '待服' },
    TAKEN: { tone: 'success', text: '已服' },
    MISSED: { tone: 'danger', text: '漏服' }
  },
  // 用药计划（MedicationPlanStatus）
  plan: {
    ACTIVE: { tone: 'success', text: '进行中' },
    DISABLED: { tone: 'neutral', text: '已停用' }
  },
  // 账号状态（AccountStatus）
  user: {
    NORMAL: { tone: 'success', text: '正常' },
    DISABLED: { tone: 'danger', text: '已封禁' }
  },
  // 老人绑定状态（BindStatus）
  bind: {
    BOUND: { tone: 'success', text: '已绑定' },
    UNBOUND: { tone: 'warning', text: '未绑定' }
  },
  // 结算状态（PaymentStatus）—— 注意是 SETTLED 不是 PAID
  payment: {
    UNPAID: { tone: 'warning', text: '未结算' },
    SETTLED: { tone: 'success', text: '已结算' }
  },
  // 履约风险 / 运营关注（§2.3「待核对 / 警示」）
  //
  // ⚠️ 键名必须与后端 `FulfillmentRisk` 枚举**逐字一致**：
  //   NORMAL / WARNING / URGENT / MANUAL_REQUIRED
  //   （backend/.../constant/FulfillmentRisk.java）
  //   本分支初版写的是 NORMAL / WATCH / MANUAL_REQUIRED —— WATCH 在后端**不存在**，
  //   URGENT 反而漏了：后端真发 URGENT 时会落到兜底分支（中性 + 裸枚举名），
  //   恰好在最该报警的那一档不报警。
  //   URGENT 与 MANUAL_REQUIRED 同为 danger（chip 只有六档 tone，装不下四级风险），
  //   两档靠**文案**区分 —— 风险等级文案一律由后端下发（fulfillmentRiskLabel），
  //   这里的 text 只是后端没给时的兜底。
  fulfillment: {
    NORMAL: { tone: 'success', text: '正常等待' },
    WARNING: { tone: 'warning', text: '等待时间较长' },
    URGENT: { tone: 'danger', text: '履约风险较高' },
    MANUAL_REQUIRED: { tone: 'danger', text: '需要人工介入' }
  }
}

const resolved = computed(() => {
  if (props.tone) return { tone: props.tone, text: props.text || props.status }
  const table = SCOPES[props.scope] || SCOPES.order
  const p = table[props.status]
  if (p) return p
  // 未识别：保持中性，且优先显示调用方给的 text，其次裸枚举名。
  // 刻意不回退到 order 表 —— 那会让别的模块的 PENDING 显示成「待接单」
  return { tone: 'neutral', text: props.text || props.status }
})

/** tone → 图标形状。形状与语义成套（§2.3「颜色/图标/文案必须成套」） */
const ICON_SHAPE = {
  success: 'check', // 已完成：勾
  danger: 'cross', // 异常：叉
  warning: 'alert', // 待核对：感叹号
  info: 'dot', // 进行中：实心点
  purple: 'dot',
  neutral: 'ring', // 待处理：空心点
}

const shape = computed(() => ICON_SHAPE[resolved.value.tone] || 'ring')
</script>

<template>
  <span :class="['nl-chip', `nl-chip--${resolved.tone}`]">
    <svg
      v-if="icon && !dot"
      class="nl-chip__icon"
      viewBox="0 0 12 12"
      width="12"
      height="12"
      fill="none"
      stroke="currentColor"
      stroke-width="1.8"
      stroke-linecap="round"
      stroke-linejoin="round"
      aria-hidden="true"
    >
      <path v-if="shape === 'check'" d="M2.5 6.3l2.3 2.3 4.7-4.9" />
      <template v-else-if="shape === 'cross'">
        <path d="M3 3l6 6M9 3l-6 6" />
      </template>
      <template v-else-if="shape === 'alert'">
        <path d="M6 2.2v4.4" />
        <circle cx="6" cy="9.4" r="0.9" fill="currentColor" stroke="none" />
      </template>
      <circle v-else-if="shape === 'dot'" cx="6" cy="6" r="3.2" fill="currentColor" stroke="none" />
      <circle v-else cx="6" cy="6" r="2.6" />
    </svg>
    <i v-else-if="dot" class="nl-chip__dot" />
    {{ props.text || resolved.text }}
  </span>
</template>

<style scoped lang="scss">
@use '@/styles/variables.scss' as *;

.nl-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 24px;
  padding: 0 8px;
  font-size: var(--nl-font-caption);
  font-weight: 500;
  line-height: 1;
  border-radius: var(--nl-radius-chip);
  white-space: nowrap;

  &__icon {
    flex-shrink: 0;
  }

  &__dot {
    flex-shrink: 0;
    width: 6px;
    height: 6px;
    border-radius: 50%;
    background: currentColor;
  }

  /* chip 内是文字，必须用「文字版」状态令牌（原色在浅底上只有 2.1~4.0:1）。
     §2.3 的六档已把「文字色 + 浅底」配好，这里一一对应，不再另调。 */
  &--success { color: var(--nl-state-done); background: var(--nl-state-done-bg); }
  &--warning { color: var(--nl-state-warn); background: var(--nl-state-warn-bg); }
  &--danger  { color: var(--nl-state-danger); background: var(--nl-state-danger-bg); }
  &--info    { color: var(--nl-state-active); background: var(--nl-state-active-bg); }
  &--purple  { color: var(--nl-purple-text); background: var(--nl-purple-bg); }
  &--neutral { color: var(--nl-state-pending); background: var(--nl-state-pending-bg); }
}
</style>
