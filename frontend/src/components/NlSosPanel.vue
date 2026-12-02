<script setup>
/**
 * 一键 SOS / 紧急求助（系统内铃声提醒 · 面向老人端适老组件）
 *
 * - 点击即触发系统内紧急铃声提醒（Web Audio API 合成双音警报，离线稳定发声）；
 * - 弹出高对比度求助提醒框，防误触关闭，支持「暂停/恢复铃声」与「我已安全，解除求助」；
 * - 完全独立于业务写接口与 localStorage，符合老人账号只读规则与隐私规范。
 */
import { ref, computed, onBeforeUnmount } from 'vue'
import { triggerElderSos } from '@/api/message'
import { createSosAlarm } from '@/utils/sosAudio'
import { formatLocalDateTime } from '@/utils/visitVoucher'

defineProps({
  elderName: {
    type: String,
    default: ''
  }
})

const alertActive = ref(false)
const muted = ref(false)
const audioSupported = ref(true)
const triggeredAt = ref('')
const lastResolvedAt = ref('')
const elapsedSeconds = ref(0)
/** 后端通知状态：idle | sending | notified | none | failed */
const notifyStatus = ref('idle')
const notifiedCount = ref(0)
const notifiedOrderNo = ref('')

const alarm = createSosAlarm({
  onAudioUnavailable: () => {
    audioSupported.value = false
  }
})

let elapsedTimer = null

const elapsedText = computed(() => {
  const mins = String(Math.floor(elapsedSeconds.value / 60)).padStart(2, '0')
  const secs = String(elapsedSeconds.value % 60).padStart(2, '0')
  return `${mins}:${secs}`
})

function startElapsedTimer() {
  stopElapsedTimer()
  elapsedSeconds.value = 0
  elapsedTimer = window.setInterval(() => {
    elapsedSeconds.value += 1
  }, 1000)
}

function stopElapsedTimer() {
  if (elapsedTimer != null) {
    window.clearInterval(elapsedTimer)
    elapsedTimer = null
  }
}

async function notifyCompanion() {
  notifyStatus.value = 'sending'
  notifiedCount.value = 0
  notifiedOrderNo.value = ''
  try {
    const res = await triggerElderSos()
    const count = Number(res?.notifiedCount ?? 0)
    notifiedCount.value = count
    notifiedOrderNo.value = res?.orderNo || ''
    notifyStatus.value = count > 0 ? 'notified' : 'none'
  } catch {
    notifyStatus.value = 'failed'
  }
}

function triggerSos() {
  const res = alarm.start()
  audioSupported.value = res.supported
  muted.value = false
  triggeredAt.value = formatLocalDateTime(new Date())
  alertActive.value = true
  startElapsedTimer()
  notifyCompanion()
}

function toggleMute() {
  if (!alertActive.value || !audioSupported.value) return
  if (muted.value) {
    const res = alarm.start()
    audioSupported.value = res.supported
    muted.value = false
  } else {
    alarm.stop()
    muted.value = true
  }
}

function resolveSos() {
  alarm.stop()
  stopElapsedTimer()
  alertActive.value = false
  muted.value = false
  lastResolvedAt.value = formatLocalDateTime(new Date())
}

onBeforeUnmount(() => {
  stopElapsedTimer()
  alarm.destroy()
})
</script>

<template>
  <section class="sos-card" aria-label="一键紧急求助">
    <div class="sos-card__top">
      <div class="sos-card__icon" aria-hidden="true">
        <svg viewBox="0 0 24 24" width="26" height="26" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
          <path d="M18 8a6 6 0 1 0-12 0c0 7-3 9-3 9h18s-3-2-3-9" />
          <path d="M13.73 21a2 2 0 0 1-3.46 0" />
          <path d="M2 8c0-2.2.7-4.3 2-6" />
          <path d="M22 8a10 10 0 0 0-2-6" />
        </svg>
      </div>
      <div class="sos-card__copy">
        <h3 class="sos-card__title">一键 SOS 紧急求助</h3>
        <p class="sos-card__desc">跌倒或突发不适时，点击立即响铃并通知当前在途陪诊员</p>
      </div>
    </div>

    <button type="button" class="sos-card__trigger" @click="triggerSos">
      <span class="sos-card__trigger-icon" aria-hidden="true">
        <svg viewBox="0 0 24 24" width="22" height="22" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
          <circle cx="12" cy="12" r="9" />
          <path d="M12 8v5" />
          <circle cx="12" cy="16.5" r="0.9" fill="currentColor" stroke="none" />
        </svg>
      </span>
      <span>一键 SOS 紧急呼叫</span>
    </button>

    <!-- 诚实告知边界：本功能会本机响铃并向当前在途接单陪诊员发送站内信与实时弹窗提醒，
         不自动通知家属或外部急救机构。 -->
    <p class="sos-card__note">
      点击后本设备立即响铃，并同步提醒<strong>当前在途接单陪诊员</strong>；
      不会自动通知家属或急救机构，如需外部救援请同时拨打 120。
    </p>

    <p v-if="lastResolvedAt" class="sos-card__history">
      上次求助已于 <span class="is-num">{{ lastResolvedAt }}</span> 确认安全并解除
    </p>

    <el-dialog
      v-model="alertActive"
      width="min(92vw, 440px)"
      top="12vh"
      :show-close="false"
      :close-on-click-modal="false"
      :close-on-press-escape="false"
      class="sos-dialog"
      append-to-body
    >
      <div
        class="sos-modal"
        role="alertdialog"
        aria-modal="true"
        aria-labelledby="sos-modal-title"
        aria-live="assertive"
      >
        <div class="sos-modal__beacon" :class="{ 'is-ringing': !muted }">
          <svg viewBox="0 0 24 24" width="38" height="38" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">
            <path d="M18 8a6 6 0 1 0-12 0c0 7-3 9-3 9h18s-3-2-3-9" />
            <path d="M13.73 21a2 2 0 0 1-3.46 0" />
          </svg>
        </div>

        <h3 id="sos-modal-title" class="sos-modal__title">紧急求助铃声提醒中</h3>
        <p class="sos-modal__status">
          <template v-if="elderName">求助人：{{ elderName }} · </template>
          <template v-if="!audioSupported">当前设备不支持自动发声，已开启全屏紧急提醒</template>
          <template v-else-if="muted">铃声已暂停，仍处于求助提醒状态</template>
          <template v-else>系统内高音警报持续响铃中，请保持原地等待协助</template>
        </p>

        <div class="sos-modal__meta">
          <div>
            <span class="sos-modal__meta-label">触发时间</span>
            <strong class="sos-modal__meta-val is-num">{{ triggeredAt }}</strong>
          </div>
          <div>
            <span class="sos-modal__meta-label">持续时长</span>
            <strong class="sos-modal__meta-val is-num">{{ elapsedText }}</strong>
          </div>
        </div>

        <p
          class="sos-modal__notify"
          :class="{
            'is-ok': notifyStatus === 'notified',
            'is-warn': notifyStatus === 'none' || notifyStatus === 'failed'
          }"
        >
          <template v-if="notifyStatus === 'sending'">正在向当前在途陪诊员发送紧急提醒…</template>
          <template v-else-if="notifyStatus === 'notified'">
            已同步通知在途陪诊员（{{ notifiedCount }} 人<template v-if="notifiedOrderNo"> · 订单 {{ notifiedOrderNo }}</template>）
          </template>
          <template v-else-if="notifyStatus === 'none'">
            当前暂无在途陪诊订单，仅本设备持续响铃，请直接联系家属或拨打 120
          </template>
          <template v-else-if="notifyStatus === 'failed'">
            陪诊员提醒发送失败，本设备持续响铃中，请直接联系家属或拨打 120
          </template>
        </p>

        <div class="sos-modal__actions">
          <button
            v-if="audioSupported"
            type="button"
            class="sos-modal__btn sos-modal__btn--mute"
            @click="toggleMute"
          >
            <svg
              v-if="muted"
              viewBox="0 0 24 24"
              width="20"
              height="20"
              fill="none"
              stroke="currentColor"
              stroke-width="2"
              stroke-linecap="round"
              stroke-linejoin="round"
              aria-hidden="true"
            >
              <polygon points="11 5 6 9 2 9 2 15 6 15 11 19 11 5" />
              <path d="M15.5 8.5a5 5 0 0 1 0 7" />
              <path d="M19 5a10 10 0 0 1 0 14" />
            </svg>
            <svg
              v-else
              viewBox="0 0 24 24"
              width="20"
              height="20"
              fill="none"
              stroke="currentColor"
              stroke-width="2"
              stroke-linecap="round"
              stroke-linejoin="round"
              aria-hidden="true"
            >
              <polygon points="11 5 6 9 2 9 2 15 6 15 11 19 11 5" />
              <line x1="23" y1="9" x2="17" y2="15" />
              <line x1="17" y1="9" x2="23" y2="15" />
            </svg>
            <span>{{ muted ? '恢复铃声提醒' : '暂停铃声' }}</span>
          </button>

          <button type="button" class="sos-modal__btn sos-modal__btn--safe" @click="resolveSos">
            <svg
              viewBox="0 0 24 24"
              width="20"
              height="20"
              fill="none"
              stroke="currentColor"
              stroke-width="2.2"
              stroke-linecap="round"
              stroke-linejoin="round"
              aria-hidden="true"
            >
              <path d="M20 6L9 17l-5-5" />
            </svg>
            <span>我已安全，解除求助</span>
          </button>
        </div>
      </div>
    </el-dialog>
  </section>
</template>

<style scoped lang="scss">
@use '@/styles/variables.scss' as *;

.sos-card {
  display: flex;
  flex-direction: column;
  gap: var(--nl-space-3);
  padding: var(--nl-space-4);
  background: var(--nl-danger-bg);
  border: var(--nl-border-width) solid var(--nl-danger);
  border-left: 5px solid var(--nl-danger);
  border-radius: var(--nl-radius-card);
  box-shadow: var(--nl-shadow-card);

  &__top {
    display: flex;
    align-items: center;
    gap: var(--nl-space-3);
  }

  &__icon {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    width: 48px;
    height: 48px;
    flex-shrink: 0;
    color: var(--nl-text-inverse);
    background: var(--nl-danger);
    border-radius: 50%;
  }

  &__copy {
    flex: 1;
    min-width: 0;
  }

  &__title {
    margin: 0;
    font-size: var(--nl-font-h2);
    font-weight: 700;
    color: var(--nl-danger-text);
  }

  &__desc {
    margin: 4px 0 0;
    font-size: var(--nl-font-caption);
    line-height: var(--nl-lh-caption);
    color: var(--nl-text-2);
  }

  &__trigger {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    gap: var(--nl-space-2);
    width: 100%;
    min-height: 56px;
    padding: var(--nl-space-3) var(--nl-space-4);
    font-size: var(--nl-font-h2);
    font-weight: 700;
    color: var(--nl-text-inverse);
    background: var(--nl-danger);
    border: none;
    border-radius: var(--nl-radius-pill);
    cursor: pointer;
    transition: opacity 0.15s ease;

    &:hover {
      opacity: 0.92;
    }

    &:active {
      opacity: 0.84;
    }
  }

  &__trigger-icon {
    display: inline-flex;
    align-items: center;
  }

  &__note {
    margin: 0;
    padding: var(--nl-space-2) var(--nl-space-3);
    font-size: var(--nl-font-caption);
    line-height: var(--nl-lh-caption);
    color: var(--nl-danger-text);
    text-align: center;
    background: var(--nl-bg-card);
    border: var(--nl-border-width) solid var(--nl-danger);
    border-radius: var(--nl-radius-sm);

    strong {
      font-weight: 700;
    }
  }

  &__history {
    margin: 0;
    font-size: var(--nl-font-caption);
    color: var(--nl-text-2);
    text-align: center;
  }
}

.sos-modal {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: var(--nl-space-4);
  padding: var(--nl-space-2) 0;
  text-align: center;

  &__beacon {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    width: 80px;
    height: 80px;
    color: var(--nl-text-inverse);
    background: var(--nl-danger);
    border-radius: 50%;
    box-shadow: 0 0 0 10px var(--nl-danger-bg);

    &.is-ringing {
      animation: sos-pulse 1.2s ease-in-out infinite;
    }
  }

  &__title {
    margin: 0;
    font-size: var(--nl-font-h1);
    font-weight: 700;
    color: var(--nl-danger-text);
  }

  &__status {
    margin: 0;
    font-size: var(--nl-font-body);
    line-height: var(--nl-lh-body);
    color: var(--nl-text-1);
  }

  &__meta {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: var(--nl-space-3);
    width: 100%;
    padding: var(--nl-space-3);
    background: var(--nl-bg-sunken);
    border: 1px solid var(--nl-border);
    border-radius: var(--nl-radius-sm);

    > div {
      display: flex;
      flex-direction: column;
      gap: 2px;
    }
  }

  &__meta-label {
    font-size: var(--nl-font-caption);
    color: var(--nl-text-2);
  }

  &__meta-val {
    font-size: var(--nl-font-body);
    font-weight: 700;
    color: var(--nl-text-1);
  }

  &__notify {
    width: 100%;
    margin: 0;
    padding: var(--nl-space-2) var(--nl-space-3);
    font-size: var(--nl-font-caption);
    line-height: var(--nl-lh-caption);
    color: var(--nl-text-2);
    background: var(--nl-bg-sunken);
    border: 1px solid var(--nl-border);
    border-radius: var(--nl-radius-sm);

    &.is-ok {
      color: var(--nl-success-text);
      background: var(--nl-success-bg);
      border-color: var(--nl-success);
    }

    &.is-warn {
      color: var(--nl-warning-text);
      background: var(--nl-warning-bg);
      border-color: var(--nl-warning);
    }
  }

  &__actions {
    display: flex;
    flex-direction: column;
    gap: var(--nl-space-3);
    width: 100%;
  }

  &__btn {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    gap: var(--nl-space-2);
    width: 100%;
    min-height: 52px;
    padding: var(--nl-space-3) var(--nl-space-4);
    font-size: var(--nl-font-body);
    font-weight: 700;
    border-radius: var(--nl-radius-pill);
    cursor: pointer;

    &--mute {
      color: var(--nl-text-1);
      background: var(--nl-bg-card);
      border: var(--nl-border-width) solid var(--nl-border-strong);
    }

    &--safe {
      color: var(--nl-text-inverse);
      background: var(--nl-success);
      border: none;
    }
  }
}

@keyframes sos-pulse {
  0%,
  100% {
    transform: scale(1);
    box-shadow: 0 0 0 8px var(--nl-danger-bg);
  }
  50% {
    transform: scale(1.06);
    box-shadow: 0 0 0 18px var(--nl-danger-bg);
  }
}

@media (prefers-reduced-motion: reduce) {
  .sos-modal__beacon.is-ringing {
    animation: none;
  }
}
</style>
