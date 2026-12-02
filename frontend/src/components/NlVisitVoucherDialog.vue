<script setup>
/**
 * 一次就医服务过程存证凭证包（弹窗预览 + 一键打印 / 导出 PDF）
 *
 * 聚合订单基本信息、6 节点打卡时间轴与坐标留痕、现场照片、医嘱转述/服务小结、
 * 服务评价及状态流转日志，供家属复盘、展示与打印留档。
 */
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { buildVisitVoucher, printVisitVoucher } from '@/utils/visitVoucher'

const props = defineProps({
  modelValue: {
    type: Boolean,
    default: false
  },
  order: {
    type: Object,
    default: null
  },
  checkins: {
    type: Array,
    default: () => []
  },
  statusLogs: {
    type: Array,
    default: () => []
  },
  review: {
    type: Object,
    default: null
  }
})

const emit = defineEmits(['update:modelValue'])

const visible = computed({
  get: () => props.modelValue,
  set: (val) => emit('update:modelValue', val)
})

const generatedAt = ref(new Date())

watch(
  () => props.modelValue,
  (open) => {
    if (open) {
      generatedAt.value = new Date()
    }
  }
)

const voucher = computed(() =>
  buildVisitVoucher({
    order: props.order,
    checkins: props.checkins,
    statusLogs: props.statusLogs,
    review: props.review,
    generatedAt: generatedAt.value
  })
)

const CN_INDEX = ['一', '二', '三', '四', '五', '六']

const sectionNumbers = computed(() => {
  let idx = 3
  const next = () => {
    const label = CN_INDEX[idx] || String(idx + 1)
    idx += 1
    return label
  }
  return {
    photos: voucher.value.servicePhotos.length ? next() : '',
    review: voucher.value.review ? next() : '',
    logs: voucher.value.statusLogs.length ? next() : ''
  }
})

const printing = ref(false)

function handlePrint() {
  if (printing.value || !props.order) return
  printing.value = true
  try {
    const ok = printVisitVoucher(voucher.value)
    if (!ok) {
      ElMessage.error('当前环境暂无法唤起打印窗口，请使用浏览器打印功能')
    }
  } finally {
    window.setTimeout(() => {
      printing.value = false
    }, 600)
  }
}
</script>

<template>
  <el-dialog
    v-model="visible"
    title="一次就医服务过程存证凭证"
    width="min(94vw, 760px)"
    top="4vh"
    class="voucher-dialog"
    append-to-body
  >
    <div v-if="order" class="voucher">
      <!-- 凭证页眉 -->
      <header class="voucher__head">
        <div class="voucher__brand">
          <span class="voucher__shield" aria-hidden="true">
            <svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <path d="M12 3l7 3v5c0 4.5-3 8.4-7 10-4-1.6-7-5.5-7-10V6l7-3z" />
              <path d="M9 12l2 2 4-4" />
            </svg>
          </span>
          <div>
            <h3 class="voucher__title">银龄伴诊 · 就医过程存证凭证</h3>
            <p class="voucher__sub">
              状态：{{ voucher.order.statusLabel }} · 生成时间：{{ voucher.generatedAt }}
            </p>
          </div>
        </div>
        <div class="voucher__codes">
          <div class="voucher__code-row">
            <span class="voucher__code-label">凭证编号</span>
            <code class="voucher__code-val">{{ voucher.voucherNo }}</code>
          </div>
          <div class="voucher__code-row">
            <span class="voucher__code-label">摘要指纹</span>
            <code class="voucher__code-val">{{ voucher.digest }}</code>
          </div>
        </div>
      </header>

      <!-- 存证完整性概览 -->
      <section class="voucher__stats" aria-label="存证统计">
        <div class="voucher__stat">
          <span class="voucher__stat-label">节点留痕进度</span>
          <strong class="voucher__stat-val is-num">
            {{ voucher.stats.doneNodes }} / {{ voucher.stats.totalNodes }}
          </strong>
        </div>
        <div class="voucher__stat">
          <span class="voucher__stat-label">现场照片留存</span>
          <strong class="voucher__stat-val is-num">{{ voucher.stats.photoCount }} 张</strong>
        </div>
        <div class="voucher__stat">
          <span class="voucher__stat-label">坐标核验状态</span>
          <strong
            class="voucher__stat-val is-num"
            :class="{ 'is-warn': voucher.stats.abnormalNodes > 0 }"
          >
            {{ voucher.stats.coordSummaryText }}
          </strong>
        </div>
      </section>

      <!-- 一、基本信息 -->
      <section class="voucher__section">
        <h4 class="voucher__sec-title">一、就诊与订单基本信息</h4>
        <dl class="voucher__grid">
          <div class="voucher__field">
            <dt>订单编号</dt>
            <dd class="is-num">{{ voucher.order.orderNo }}</dd>
          </div>
          <div class="voucher__field">
            <dt>就诊人</dt>
            <dd>
              {{ voucher.order.elderName }}
              <template v-if="voucher.order.elderAge != null">
                （{{ voucher.order.elderAge }} 岁）
              </template>
            </dd>
          </div>
          <div class="voucher__field">
            <dt>服务类型</dt>
            <dd>{{ voucher.order.serviceTypeLabel }}</dd>
          </div>
          <div class="voucher__field">
            <dt>接单陪诊员</dt>
            <dd>{{ voucher.order.companionName }}</dd>
          </div>
          <div v-if="voucher.order.hospital" class="voucher__field">
            <dt>就诊医院</dt>
            <dd>
              {{ voucher.order.hospital }}
              <template v-if="voucher.order.department"> · {{ voucher.order.department }}</template>
            </dd>
          </div>
          <div class="voucher__field">
            <dt>{{ voucher.order.hospital ? '就诊时间' : '预约时间' }}</dt>
            <dd class="is-num">{{ voucher.order.visitTime }}</dd>
          </div>
          <div class="voucher__field voucher__field--full">
            <dt>服务地址</dt>
            <dd>{{ voucher.order.address }}</dd>
          </div>
          <div class="voucher__field">
            <dt>服务费用</dt>
            <dd class="is-num">
              {{ voucher.order.feeText }}
              <template v-if="voucher.order.actualFeeText">
                （实际结算 {{ voucher.order.actualFeeText }}）
              </template>
              · {{ voucher.order.paymentStatusLabel }}
            </dd>
          </div>
          <div class="voucher__field">
            <dt>下单时间</dt>
            <dd class="is-num">{{ voucher.order.createTime }}</dd>
          </div>
          <div v-if="voucher.order.acceptTime" class="voucher__field">
            <dt>接单时间</dt>
            <dd class="is-num">{{ voucher.order.acceptTime }}</dd>
          </div>
          <div v-if="voucher.order.finishTime" class="voucher__field">
            <dt>完成时间</dt>
            <dd class="is-num">{{ voucher.order.finishTime }}</dd>
          </div>
          <div v-if="voucher.order.remark" class="voucher__field voucher__field--full">
            <dt>家属备注</dt>
            <dd>{{ voucher.order.remark }}</dd>
          </div>
          <div v-if="voucher.order.cancelReason" class="voucher__field voucher__field--full">
            <dt>取消原因</dt>
            <dd>{{ voucher.order.cancelReason }}</dd>
          </div>
        </dl>
      </section>

      <!-- 二、服务过程节点时间轴与坐标留痕 -->
      <section class="voucher__section">
        <h4 class="voucher__sec-title">二、服务过程节点时间轴与坐标留痕</h4>
        <ol class="voucher__nodes">
          <li
            v-for="node in voucher.nodes"
            :key="node.node"
            class="voucher__node"
            :class="{ 'is-done': node.done, 'is-abnormal': node.isAbnormal }"
          >
            <div class="voucher__node-head">
              <span class="voucher__node-title">{{ node.index }}. {{ node.label }}</span>
              <span
                class="voucher__badge"
                :class="
                  !node.done
                    ? 'is-muted'
                    : node.isAbnormal
                      ? 'is-warn'
                      : 'is-ok'
                "
              >
                {{ !node.done ? '未打卡' : node.isAbnormal ? '异常打卡' : '已留痕' }}
              </span>
            </div>
            <template v-if="node.done">
              <div class="voucher__node-meta">
                <span v-if="node.checkinTime" class="is-num">时间：{{ node.checkinTime }}</span>
                <span v-if="node.address">地点：{{ node.address }}</span>
                <span v-if="node.coordsText" class="is-num">坐标(WGS84)：{{ node.coordsText }}</span>
                <span v-if="node.distance != null" class="is-num">距目标点：{{ node.distance }} 米</span>
                <span v-if="node.operatorName">记录人：{{ node.operatorName }}</span>
              </div>
              <div v-if="node.photos.length" class="voucher__photos">
                <el-image
                  v-for="(src, idx) in node.photos"
                  :key="`${node.node}-${idx}`"
                  :src="src"
                  :preview-src-list="node.photos"
                  :initial-index="idx"
                  preview-teleported
                  fit="cover"
                  class="voucher__photo"
                />
              </div>
            </template>
            <p v-else class="voucher__node-empty">该节点暂无打卡记录</p>
          </li>
        </ol>
      </section>

      <!-- 三、医嘱转述与服务小结 -->
      <section class="voucher__section">
        <h4 class="voucher__sec-title">三、医嘱转述与服务小结</h4>
        <div class="voucher__summary">
          {{
            voucher.order.serviceSummary ||
            '暂无服务小结记录（服务完成后由陪诊员补充提交）。'
          }}
        </div>
      </section>

      <!-- 服务现场与取药凭证照片 -->
      <section v-if="voucher.servicePhotos.length" class="voucher__section">
        <h4 class="voucher__sec-title">
          {{ sectionNumbers.photos }}、服务现场与取药凭证照片（{{ voucher.servicePhotos.length }} 张）
        </h4>
        <div class="voucher__photos">
          <el-image
            v-for="(src, idx) in voucher.servicePhotos"
            :key="`service-photo-${idx}`"
            :src="src"
            :preview-src-list="voucher.servicePhotos"
            :initial-index="idx"
            preview-teleported
            fit="cover"
            class="voucher__photo"
          />
        </div>
      </section>

      <!-- 服务评价记录 -->
      <section v-if="voucher.review" class="voucher__section">
        <h4 class="voucher__sec-title">{{ sectionNumbers.review }}、服务评价记录</h4>
        <div class="voucher__summary">
          <div class="voucher__review-head">
            <strong class="is-num">{{ voucher.review.score ?? '—' }} 星</strong>
            <span class="voucher__log-time is-num">{{ voucher.review.createTime }}</span>
            <span v-if="!voucher.review.isValid" class="voucher__badge is-muted">
              平台已裁定为无效评价
            </span>
          </div>
          <p v-if="voucher.review.content" class="voucher__review-text">
            {{ voucher.review.content }}
          </p>
        </div>
      </section>

      <!-- 订单状态流转记录 -->
      <section v-if="voucher.statusLogs.length" class="voucher__section">
        <h4 class="voucher__sec-title">{{ sectionNumbers.logs }}、订单状态流转记录</h4>
        <ul class="voucher__logs">
          <li v-for="(log, idx) in voucher.statusLogs" :key="`log-${idx}`" class="voucher__log">
            <span class="voucher__log-time is-num">{{ log.operateTime }}</span>
            <span class="voucher__log-main">
              <strong>{{ log.statusLabel }}</strong>
              <template v-if="log.operatorName"> · {{ log.operatorName }}</template>
            </span>
            <span v-if="log.remark" class="voucher__log-remark">{{ log.remark }}</span>
          </li>
        </ul>
      </section>

      <!-- 免责声明 -->
      <footer class="voucher__footer">
        <p class="voucher__disclaimer">{{ voucher.disclaimer }}</p>
      </footer>
    </div>

    <template #footer>
      <div class="voucher__actions">
        <el-button @click="visible = false">关闭</el-button>
        <el-button type="primary" :loading="printing" @click="handlePrint">
          <span class="voucher__btn-icon" aria-hidden="true">
            <svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
              <path d="M6 9V3h12v6" />
              <path d="M6 18H4a2 2 0 0 1-2-2v-5a2 2 0 0 1 2-2h16a2 2 0 0 1 2 2v5a2 2 0 0 1-2 2h-2" />
              <rect x="6" y="14" width="12" height="7" />
            </svg>
          </span>
          打印 / 导出 PDF
        </el-button>
      </div>
    </template>
  </el-dialog>
</template>

<style scoped lang="scss">
@use '@/styles/variables.scss' as *;

.voucher {
  display: flex;
  flex-direction: column;
  gap: var(--nl-space-4);
  max-height: 70vh;
  overflow-y: auto;
  padding-right: var(--nl-space-1);

  &__head {
    display: flex;
    flex-wrap: wrap;
    align-items: flex-start;
    justify-content: space-between;
    gap: var(--nl-space-3);
    padding-bottom: var(--nl-space-3);
    border-bottom: 2px solid var(--nl-primary);
  }

  &__brand {
    display: flex;
    align-items: center;
    gap: var(--nl-space-3);
  }

  &__shield {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    width: 40px;
    height: 40px;
    color: var(--nl-primary-text);
    background: var(--nl-primary-light);
    border-radius: var(--nl-radius-sm);
    flex-shrink: 0;
  }

  &__title {
    margin: 0;
    font-size: var(--nl-font-h2);
    font-weight: 700;
    color: var(--nl-text-1);
  }

  &__sub {
    margin: 2px 0 0;
    font-size: var(--nl-font-caption);
    color: var(--nl-text-2);
  }

  &__codes {
    display: flex;
    flex-direction: column;
    gap: 4px;
    padding: var(--nl-space-2) var(--nl-space-3);
    background: var(--nl-bg-sunken);
    border: 1px solid var(--nl-border);
    border-radius: var(--nl-radius-sm);
  }

  &__code-row {
    display: flex;
    align-items: center;
    gap: var(--nl-space-2);
    font-size: var(--nl-font-caption);
  }

  &__code-label {
    color: var(--nl-text-2);
  }

  &__code-val {
    font-family: var(--nl-font-num);
    font-weight: 600;
    color: var(--nl-primary-text);
  }

  &__stats {
    display: grid;
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: var(--nl-space-3);
  }

  &__stat {
    display: flex;
    flex-direction: column;
    gap: 2px;
    padding: var(--nl-space-3);
    background: var(--nl-bg-sunken);
    border: 1px solid var(--nl-border);
    border-radius: var(--nl-radius-sm);
  }

  &__stat-label {
    font-size: var(--nl-font-caption);
    color: var(--nl-text-2);
  }

  &__stat-val {
    font-size: var(--nl-font-h2);
    font-weight: 700;
    color: var(--nl-text-1);

    &.is-warn {
      color: var(--nl-warning-text);
    }
  }

  &__section {
    display: flex;
    flex-direction: column;
    gap: var(--nl-space-2);
  }

  &__sec-title {
    margin: 0;
    padding-left: var(--nl-space-2);
    font-size: var(--nl-font-h3);
    font-weight: 700;
    color: var(--nl-text-1);
    border-left: 3px solid var(--nl-primary);
  }

  &__grid {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: var(--nl-space-2) var(--nl-space-4);
    margin: 0;
    padding: var(--nl-space-3);
    background: var(--nl-bg-sunken);
    border: 1px solid var(--nl-border);
    border-radius: var(--nl-radius-sm);
  }

  &__field {
    display: flex;
    flex-direction: column;
    gap: 2px;

    &--full {
      grid-column: 1 / -1;
    }

    dt {
      font-size: var(--nl-font-caption);
      color: var(--nl-text-2);
    }

    dd {
      margin: 0;
      font-size: var(--nl-font-body);
      color: var(--nl-text-1);
      word-break: break-word;
    }
  }

  &__nodes {
    display: flex;
    flex-direction: column;
    gap: var(--nl-space-2);
    padding: 0;
    margin: 0;
    list-style: none;
  }

  &__node {
    padding: var(--nl-space-3);
    background: var(--nl-bg-card);
    border: 1px solid var(--nl-border);
    border-radius: var(--nl-radius-sm);

    &:not(.is-done) {
      background: var(--nl-bg-sunken);
    }

    &.is-abnormal {
      border-color: var(--nl-warning);
      background: var(--nl-warning-bg);
    }
  }

  &__node-head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: var(--nl-space-2);
    margin-bottom: var(--nl-space-1);
  }

  &__node-title {
    font-size: var(--nl-font-body);
    font-weight: 600;
    color: var(--nl-text-1);
  }

  &__badge {
    padding: 2px 10px;
    font-size: var(--nl-font-caption);
    font-weight: 600;
    border-radius: var(--nl-radius-pill);

    &.is-ok {
      color: var(--nl-success-text);
      background: var(--nl-success-bg);
    }

    &.is-warn {
      color: var(--nl-warning-text);
      background: var(--nl-warning-bg);
    }

    &.is-muted {
      color: var(--nl-text-2);
      background: var(--nl-bg-sunken);
    }
  }

  &__node-meta {
    display: flex;
    flex-wrap: wrap;
    gap: 4px var(--nl-space-4);
    font-size: var(--nl-font-caption);
    color: var(--nl-text-2);
  }

  &__node-empty {
    margin: 0;
    font-size: var(--nl-font-caption);
    color: var(--nl-text-2);
  }

  &__photos {
    display: flex;
    flex-wrap: wrap;
    gap: var(--nl-space-2);
    margin-top: var(--nl-space-2);
  }

  &__photo {
    width: 88px;
    height: 88px;
    border-radius: var(--nl-radius-sm);
    border: 1px solid var(--nl-border);
    overflow: hidden;
  }

  &__summary {
    padding: var(--nl-space-3);
    font-size: var(--nl-font-body);
    line-height: var(--nl-lh-body);
    color: var(--nl-text-1);
    white-space: pre-wrap;
    background: var(--nl-bg-sunken);
    border: 1px solid var(--nl-border);
    border-radius: var(--nl-radius-sm);
  }

  &__review-head {
    display: flex;
    flex-wrap: wrap;
    align-items: center;
    gap: var(--nl-space-2);
  }

  &__review-text {
    margin: var(--nl-space-2) 0 0;
  }

  &__logs {
    display: flex;
    flex-direction: column;
    gap: var(--nl-space-2);
    padding: 0;
    margin: 0;
    list-style: none;
  }

  &__log {
    display: flex;
    flex-wrap: wrap;
    align-items: baseline;
    gap: var(--nl-space-2);
    padding: var(--nl-space-2) var(--nl-space-3);
    font-size: var(--nl-font-caption);
    background: var(--nl-bg-sunken);
    border-radius: var(--nl-radius-sm);
  }

  &__log-time {
    color: var(--nl-text-2);
  }

  &__log-main {
    color: var(--nl-text-1);
  }

  &__log-remark {
    color: var(--nl-text-2);
  }

  &__footer {
    padding-top: var(--nl-space-3);
    border-top: 1px dashed var(--nl-border-strong);
  }

  &__disclaimer {
    margin: 0;
    font-size: var(--nl-font-caption);
    line-height: var(--nl-lh-caption);
    color: var(--nl-text-2);
  }

  &__actions {
    display: flex;
    justify-content: flex-end;
    gap: var(--nl-space-2);
  }

  &__btn-icon {
    display: inline-flex;
    align-items: center;
    margin-right: 6px;
  }
}

@media (max-width: 640px) {
  .voucher {
    &__stats,
    &__grid {
      grid-template-columns: 1fr;
    }
  }
}
</style>
