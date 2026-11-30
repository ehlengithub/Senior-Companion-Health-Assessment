<script setup>
/**
 * 下单 · Step3（M-09 · docs/design/design.md §4 · PRD §6.3「本服务为线下结算」硬口径）
 *
 * - 顶部 NlStepHeader 3-2-3
 * - 「本服务为线下结算」顶部提示条（合规）
 * - 信息确认：就诊人 / 医院 + 科室 / 就诊时间 / 医院地址（文字，无地图）/ 服务费
 * - 底部 Primary「提交订单」 + Ghost「返回修改」
 * - 形态自适应：正文只写一份，由 NlPageShell 决定套 Mobile 还是 Desktop 壳（ADR-0007）
 *
 * ⚠️ 与骨架版的差异（联调时暴露的两处真实问题）：
 *
 *   1. **删掉了臆造的「上门接送费 ¥30」。** 后端 `companion_order` 只有 `fee` 一个金额，
 *      `OrderServiceImpl#resolveFee` 也只算一道价。骨架版凭空加了一笔
 *      「上门接送费」，让页面合计与落库金额对不上 ——
 *      这是一期「线上记账 + 线下结算」下最容易被追着问的地方，不能留。
 *
 *   2. **提交时不传 `fee`，也不再自己算。** ADR-0025 起服务费由
 *      `ServiceSkuService#quote` 统一给出（页面用 `GET /api/order/quote` 预览，
 *      下单时后端用同一口径重算并快照）。旧的 `estimateFee` 镜像已删除 ——
 *      6 个 SKU × 两个时段之后，镜像漂移会从「一个数字不对」变成「六套价格各自漂移」。
 */
import { computed, reactive, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { NlPageShell, NlStepHeader, NlCard } from '@/components'
import { quoteOrder } from '@/api/order'
import { useOrderDraftStore } from '@/store/modules/orderDraft'
import { createOrder } from '@/api/order'
import { formatDateTime } from '@/utils/format'
import { confirmThen } from '@/utils/confirm'

const route = useRoute()
const router = useRouter()
const draft = useOrderDraftStore()

/**
 * step2 带过来的就诊人 id —— 用来与草稿**交叉核对**。
 *
 * ⚠️ 这是「给错误的人下单」的最后一道闸门：
 * 家属在 step1 选 A → step2 → 回 step1 改选 B → 再下一步，
 * 若中途任何一环没同步，草稿里的就诊人就会和用户以为的不一致。
 * 下单不可逆，所以宁可退回重选，也不能猜。
 */
const queryElderId = computed(() => Number(route.query.elderId) || 0)

const form = reactive({
  remark: '',
  submitting: false
})

/* ---------- 闸门：draft 不完整或就诊人对不上，就退回 step1 ---------- */
onMounted(() => {
  if (!draft.isComplete) {
    // ⚠️ 草稿只存内存（防共用手机串号），页面刷新就没了 ——
    // 所以「不完整」最常见的原因就是刷新。原来的提示
    // 「下单信息不完整，请重新填写」没说清原因，用户会以为是自己哪里填错了，
    // 反复点、反复被弹回。
    ElMessage.warning('页面刷新后下单信息已清空，请重新选择')
    // 用 replace 而不是 push：避免用户在浏览器里「后退」又回到这个空页面
    router.replace('/family/order/step1')
    return
  }
  if (queryElderId.value && queryElderId.value !== draft.elderId) {
    ElMessage.warning('就诊人已变更，请重新选择就诊人')
    router.replace('/family/order/step1')
  }
})

/** 回 step2 换就诊人 / 改医院时间 */
function changeElder() {
  router.push('/family/order/step1')
}

/**
 * 服务类型（ADR-0025）：展示用，并决定「医院 / 科室」这两行要不要出现。
 */
const sku = computed(() => draft.serviceSku || null)

/* ---------- 报价（ADR-0025）：金额只认后端 ---------- */
const quote = ref(null)
const previewFee = computed(() => quote.value?.finalFee || null)

async function loadQuote() {
  if (!sku.value?.id || !draft.visitTime) {
    quote.value = null
    return
  }
  try {
    quote.value = await quoteOrder({ serviceSkuId: sku.value.id, visitTime: draft.visitTime })
  } catch {
    // 报价失败不阻断确认页：金额区退回「以订单为准」，提交仍会成功（后端会算）
    quote.value = null
  }
}

onMounted(loadQuote)

async function submit() {
  // ⚠️ in-flight 锁必须在**任何 await 之前**同步置位（连下面那个确认框的 await 都在其后）：
  //    否则两次调用会一起穿过 await，锁形同虚设。
  if (form.submitting) return
  form.submitting = true
  if (!draft.isComplete) {
    form.submitting = false
    ElMessage.warning('页面刷新后下单信息已清空，请重新选择')
    router.replace('/family/order/step1')
    return
  }
  // ⚠️ 提交前再核对一次就诊人：URL 里的 id 与草稿必须一致
  if (queryElderId.value && queryElderId.value !== draft.elderId) {
    form.submitting = false
    ElMessage.warning('就诊人已变更，请重新选择就诊人')
    router.replace('/family/order/step1')
    return
  }

  // confirmThen 把「用户是否点了确认」变成布尔：点「再看看」返回 false
  const ok = await confirmThen(() =>
    ElMessageBox.confirm(
      `提交后订单将进入接单大厅，陪诊员接单后会推送通知。`
        + `服务费约 ¥${previewFee.value} 为线上记账，最终由线下结算。`,
      '确认提交',
      { confirmButtonText: '提交订单', cancelButtonText: '再看看' }
    )
  )
  if (!ok) {
    // 用户点「再看看」→ 解除 in-flight 锁，允许他改完再提交
    form.submitting = false
    return
  }

  try {
    const result = await createOrder({
      elderId: draft.elderId,
      serviceSkuId: draft.serviceSku.id,
      // 代办类可能没有医院 / 科室（ADR-0025）：不传而不是传空串 ——
      // 后端按 SKU 的 requiresHospital / requiresDepartment 判定，空串会被当成「填了空」
      hospital: draft.hospital?.name || undefined,
      department: draft.department || undefined,
      visitTime: draft.visitTime,
      address: draft.hospital?.address || draft.addressFallback,
      // ⚠️ 经纬度必须带：不传的话订单坐标写成 NULL，
      //    M5 打卡的「是否到达陪诊地点」距离校验会被静默跳过（见 OrderCreateDTO 类注释）
      longitude: draft.hospital?.longitude,
      latitude: draft.hospital?.latitude,
      remark: form.remark || undefined
      // 刻意不传 fee：由后端按订单所属 SKU 计算并快照，前端不参与定价
    })

    ElMessage.success(`订单已提交，订单号 ${result.orderNo}`)
    // 提交成功即清草稿，避免用户再下一单时带出上一单的老人/医院
    const orderId = result.orderId
    draft.reset()
    // 直接进详情页而不是列表页：用户此刻最想知道的是「这一单现在是什么状态」，
    // 列表页还要他自己再点一次。replace 避免后退回到已提交的表单
    router.replace(`/family/order/${orderId}`)
  } catch {
    // 失败提示已由 axios 拦截器统一弹出；草稿保留，用户可以改完再提交
  } finally {
    form.submitting = false
  }
}

function back() {
  router.back()
}
</script>

<template>
  <NlPageShell title="确认订单" has-cta>
    <NlStepHeader :model-value="3" />

    <section class="block">
      <!-- 顶部「本服务为线下结算」提示条 (docs/design/design.md §6.3 硬约束) -->
      <div class="notice">
        <svg viewBox="0 0 16 16" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
          <circle cx="8" cy="8" r="7" />
          <path d="M8 5v3.5" />
          <circle cx="8" cy="11" r="0.6" fill="currentColor" />
        </svg>
        <span>本服务为线下结算：服务费仅做线上记账，实际费用在服务完成后由双方线下结清，平台不代收。</span>
      </div>

      <h2 class="nl-h2 block__title">订单信息</h2>
      <ul class="confirm-list">
        <li class="row">
          <span class="row__key">就诊人</span>
          <span class="row__val">
            <span class="nl-h3">{{ draft.elderName || '—' }}</span>
            <!-- ⚠️ 提交前最后一眼：这一单是给谁下的，必须能当场改 -->
            <el-link type="primary" underline="never" class="row__change" @click="changeElder">
              更换
            </el-link>
          </span>
        </li>
        <li class="row">
          <span class="row__key">服务类型</span>
          <span class="row__val">
            <span class="nl-h3">{{ sku?.name || '—' }}</span>
          </span>
        </li>
        <li v-if="draft.hospital?.name" class="row">
          <span class="row__key">医院</span>
          <span class="row__val">
            <span class="nl-h3">{{ draft.hospital.name }}</span>
            <span class="nl-caption nl-text-muted">{{ draft.hospital.level }}</span>
          </span>
        </li>
        <li v-if="draft.department" class="row">
          <span class="row__key">就诊科室</span>
          <span class="row__val">
            <span class="nl-body">{{ draft.department }}</span>
          </span>
        </li>
        <li class="row">
          <span class="row__key">就诊时间</span>
          <span class="row__val">
            <span class="nl-h3 is-num">{{ formatDateTime(draft.visitTime) }}</span>
          </span>
        </li>
        <li class="row">
          <span class="row__key">医院地址</span>
          <span class="row__val">
            <span class="nl-body">{{ draft.hospital?.address || '—' }}</span>
            <span class="nl-caption nl-text-muted">（文字地址·一期无地图导航）</span>
          </span>
        </li>
        <li class="row row--remark">
          <span class="row__key">备注信息</span>
          <span class="row__val">
            <el-input
              v-model="form.remark"
              type="textarea"
              :rows="2"
              maxlength="500"
              show-word-limit
              placeholder="选填，如：老人腿脚不便、需轮椅、听力较差请大声沟通"
            />
          </span>
        </li>
      </ul>

      <NlCard title="费用说明" class="fee-card">
        <div class="fee-row">
          <span>预估服务费</span>
          <span class="is-num fee-row__val">{{ previewFee ? `¥${previewFee}` : '以订单为准' }}</span>
        </div>
        <p class="nl-caption nl-text-muted fee-hint">
          金额由该服务类型的基础价加「夜间或周末加价」构成；具体价格以下单页实时报价为准。
          费用仅做线上记账，实际金额在服务完成后由双方线下结清。
        </p>
        <p v-if="sku?.durationMinutes" class="nl-caption nl-text-muted fee-hint">
          参考时长约 {{ sku.durationMinutes }} 分钟；超时部分按费用明细另记，同样在线下结算。
        </p>
      </NlCard>
    </section>

    <template #cta>
      <div class="cta">
        <el-button size="large" round :disabled="form.submitting" @click="back">返回修改</el-button>
        <el-button
          type="primary"
          size="large"
          round
          class="cta__primary"
          :loading="form.submitting"
          @click="submit"
        >
          提交订单
        </el-button>
      </div>
    </template>
  </NlPageShell>
</template>

<style scoped lang="scss">
@use '@/styles/variables.scss' as *;

.block {
  padding: 0 var(--nl-gutter);

  &__title {
    margin: var(--nl-space-5) 0 var(--nl-space-3);
  }
}

.notice {
  display: flex;
  gap: var(--nl-space-2);
  align-items: flex-start;
  padding: var(--nl-space-3);
  font-size: var(--nl-font-caption);
  line-height: 1.6;
  color: var(--nl-warning-text);
  background: var(--nl-warning-bg);
  border-radius: var(--nl-radius-card);

  svg {
    flex-shrink: 0;
    margin-top: 2px;
  }
}

.confirm-list {
  padding: 0;
  margin: 0;
  background: var(--nl-bg-card);
  border-radius: var(--nl-radius-card);
  list-style: none;
  overflow: hidden;
}

.row {
  display: flex;
  gap: var(--nl-space-3);
  align-items: flex-start;
  padding: var(--nl-space-3) var(--nl-space-4);
  border-bottom: 1px solid var(--nl-divider);

  &:last-child {
    border-bottom: none;
  }

  &__key {
    flex-shrink: 0;
    width: 80px;
    font-size: var(--nl-font-caption);
    color: var(--nl-text-2);
    padding-top: 2px;
  }

  &__val {
    flex: 1;
    display: flex;
    flex-direction: column;
    gap: 2px;
  }

  /* 「更换」入口：与姓名同列，点它回到 step1 换人 */
  &__change {
    align-self: flex-start;
    font-size: var(--nl-font-caption);
  }
}

.fee-card {
  margin-top: var(--nl-space-5);
}

.fee-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-size: var(--nl-font-body);
  color: var(--nl-text-2);

  &__val {
    font-size: var(--nl-font-h2);
    font-weight: 700;
    color: var(--nl-primary-text);
  }
}

.fee-hint {
  margin: 0;
  line-height: 1.6;
}

.cta {
  display: flex;
  gap: var(--nl-space-3);
  padding: var(--nl-space-4);
  background: var(--nl-bg-card);
  box-shadow: var(--nl-shadow-float);

  :deep(.el-button) {
    flex: 1;
  }

  &__primary {
    flex: 2;
    font-size: var(--nl-font-h3);
    font-weight: 500;
  }
}
</style>
