<script setup>
/**
 * NlComplianceBar · 页面级常驻免责条（《设计定位》v1.0 §5.2 / §8）
 *
 * 规范要求：常驻、**浅琥珀底 #FFF4E0 + 琥珀字**、字号 ≥13、
 * 附「了解更多」链接、**不被底部卡片遮挡**。
 *
 * ── 为什么不是 sticky（改造前就是 sticky，但没真正做到常驻）──────────────
 * sticky 只能把元素「钉」在它自己的文档流位置附近：元素本身在折叠线以下时，
 * 它不会自己浮上来。实测在 390×844 上把内容加长后，这条声明就被推到首屏之外了。
 *
 * ── 现在的做法 ─────────────────────────────────────────────────
 * 外层 <footer> 留在文档流里占位（高度由下面那条固定条实测得出并写入
 * --nl-compliance-h），内层 .nl-compliance 在**移动端** position: fixed
 * 贴在底部导航之上；桌面端保持普通流内布局 —— 桌面是在 720/1120 居中列里，
 * 固定条会横跨整屏，反而更糟。
 *
 * ── 叠放顺序 ───────────────────────────────────────────────────
 * 底部导航 z-index: 10，本条第 9，确保不盖住导航；内容区另有
 * NlPhoneShell 的 tabbar 底部留白，本组件再补自身高度，最后一张卡片不被遮。
 */
import { ref, onMounted, onBeforeUnmount, nextTick } from 'vue'

defineProps({
  /** 默认药品免责声明 */
  text: {
    type: String,
    default: '本页仅提供药品通用信息，不构成任何用药建议，请遵医嘱。'
  },
  /** 「了解更多」按钮文案；留空则不渲染（有些页面已在上文给过完整说明） */
  moreText: { type: String, default: '' }
})

const emit = defineEmits(['more'])

const rootRef = ref(null)
const barRef = ref(null)
let ro = null

/** 把固定条的实际高度写回流内占位，避免遮住最后一张卡片 */
function syncHeight() {
  if (!rootRef.value || !barRef.value) return
  const h = Math.ceil(barRef.value.getBoundingClientRect().height)
  if (h > 0) rootRef.value.style.setProperty('--nl-compliance-h', `${h}px`)
}

onMounted(async () => {
  await nextTick()
  syncHeight()
  if (typeof ResizeObserver !== 'undefined' && barRef.value) {
    // 文案变长 / 字体放大（老人模式）/ 旋转屏幕都会改变高度，必须跟着更新
    ro = new ResizeObserver(syncHeight)
    ro.observe(barRef.value)
  }
})

onBeforeUnmount(() => {
  ro?.disconnect()
  ro = null
})
</script>

<template>
  <footer ref="rootRef" class="nl-compliance-root">
    <div ref="barRef" class="nl-compliance" role="note">
      <svg viewBox="0 0 16 16" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
        <circle cx="8" cy="8" r="7" />
        <path d="M8 5v3.5" />
        <circle cx="8" cy="11" r="0.6" fill="currentColor" />
      </svg>
      <span class="nl-compliance__text">{{ text }}</span>
      <button v-if="moreText" type="button" class="nl-compliance__more" @click="emit('more')">
        {{ moreText }}
      </button>
      <slot />
    </div>
  </footer>
</template>

<style scoped lang="scss">
@use '@/styles/variables.scss' as *;

/* 流内占位：高度取固定条实测值，使最后一张卡片不会被遮住 */
.nl-compliance-root {
  width: 100%;
  flex-shrink: 0;
}

.nl-compliance {
  display: flex;
  gap: var(--nl-space-2);
  align-items: center;
  padding: var(--nl-space-3) var(--nl-gutter);
  font-size: var(--nl-font-caption);
  color: var(--nl-state-warn);
  text-align: left;
  /* §5.2：浅琥珀底 + 琥珀字 */
  background: var(--nl-state-warn-bg);
  border-top: 1px solid var(--nl-border);

  svg {
    flex-shrink: 0;
    color: var(--nl-state-warn);
  }

  &__text {
    flex: 1;
    min-width: 0;
    line-height: var(--nl-lh-caption);
  }

  &__more {
    flex-shrink: 0;
    /* 触控区不小于 44（§4），视觉上仍是文字链 */
    min-height: 44px;
    padding: 0 var(--nl-space-1);
    font-size: var(--nl-font-caption);
    font-weight: 600;
    color: var(--nl-state-warn);
    text-decoration: underline;
    background: transparent;
    border: none;
    cursor: pointer;
  }

  /* 移动端：贴在底部导航之上（导航 z-index 10，本条 9） */
  @media (max-width: 767px) {
    position: fixed;
    right: 0;
    bottom: calc(#{$nl-tabbar-height} + #{$nl-tabbar-padding-v} * 2 + env(safe-area-inset-bottom, 0));
    left: 0;
    z-index: 9;
    padding-bottom: calc(var(--nl-space-3) + env(safe-area-inset-bottom, 0));
    box-shadow: var(--nl-shadow-float);
  }
}

/* 只有移动端才需要那层占位 */
@media (max-width: 767px) {
  .nl-compliance-root {
    height: var(--nl-compliance-h, 52px);
  }
}
</style>
