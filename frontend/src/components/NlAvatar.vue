<script setup>
/**
 * NlAvatar · 头像组件
 *
 * 支持 image url / 默认字母回退；尺寸 32 / 40 / 48 / 56 / 72
 * tone 用于默认背景色（与 age 关联：老人端绿；陪诊员蓝；管理员紫）
 */
import { computed, ref, watch } from 'vue'
import { TONES_BADGE, oneOf } from './nlEnumProps'

const props = defineProps({
  src: { type: String, default: '' },
  /** 字母回退（当 src 不存在时显示） */
  fallback: { type: String, default: '' },
  size: { type: [String, Number], default: 40 },
  /**
   * 底色档：primary / success / warning / danger / purple / info / neutral
   *
   * <p>⚠️ 这是**枚举值**，不是自由字符串：写一个未实现的值（如 `tone="brand"`）
   * 会渲染出一个无背景色的头像，而且不报错。`componentGuard` 只能挡「未声明的 prop」，
   * 挡不住「已声明但取值非法」—— 所以用 {@link oneOf} 当场告警。</p>
   */
  tone: {
    type: String,
    default: 'primary',
    validator: oneOf(TONES_BADGE)
  },
  /** 是否显示健康徽标（如老人的「健康」chip） */
  badge: { type: String, default: '' }
})

const px = computed(() => `${props.size}px`)
/**
 * 昵称首字字号 = 直径 × 0.42，但**不低于 12px**。
 *
 * 24px 的头像（列表行里的陪诊员/家属）按 0.42 算出来是 10px，
 * 是全站最小的文字，在《设计定位》§10「辅助字号不小于 13」的样式扫描里会被判为违规。
 * 首字本身是装饰字形、不承载信息，但它没有理由比 Tab 标签（12px，§3.1 允许的下限）还小。
 */
const fontPx = computed(() => `${Math.max(12, Math.round(props.size * 0.42))}px`)
const imageAvailable = ref(false)

// 头像地址失效时回退到昵称首字，避免出现浏览器的破损图片图标。
watch(
  () => props.src,
  (src) => {
    imageAvailable.value = !!src
  },
  { immediate: true }
)

function handleImageError() {
  imageAvailable.value = false
}
</script>

<template>
  <span :class="['nl-avatar', `is-${tone}`]" :style="{ width: px, height: px }">
    <img v-if="imageAvailable" :src="src" :alt="fallback" @error="handleImageError" />
    <span v-else class="nl-avatar__text" :style="{ fontSize: fontPx }">{{ fallback }}</span>
    <span v-if="badge" class="nl-avatar__badge">{{ badge }}</span>
  </span>
</template>

<style scoped lang="scss">
@use '@/styles/variables.scss' as *;

.nl-avatar {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  overflow: hidden;
  background: var(--nl-primary-light);
  border-radius: 50%;

  img {
    width: 100%;
    height: 100%;
    object-fit: cover;
  }

  &__text {
    font-family: var(--nl-font-cn);
    font-weight: 600;
    color: var(--nl-primary-text);
  }

  &__badge {
    position: absolute;
    right: -4px;
    bottom: -2px;
    padding: 2px 6px;
    font-size: var(--nl-font-micro);
    font-weight: 500;
    color: var(--nl-text-inverse);
    background: var(--nl-success);
    border: 1.5px solid var(--nl-bg-card);
    border-radius: 999px;
  }

  &.is-primary {
    background: var(--nl-primary-light);
  }
  &.is-success {
    background: var(--nl-success-bg);
  }
  &.is-warning {
    background: var(--nl-warning-bg);
  }
  &.is-danger {
    background: var(--nl-danger-bg);
  }
  &.is-purple {
    background: var(--nl-purple-bg);
  }
  &.is-info {
    background: var(--nl-info-bg);
  }
  &.is-neutral {
    background: var(--nl-neutral-chip);
  }

  /* 反色底（主色渐变头部）上的头像：半透明白底 + 白字 */
  &.is-inverse {
    background: var(--nl-overlay-light);
  }

  &.is-primary .nl-avatar__text {
    color: var(--nl-primary-text);
  }
  &.is-success .nl-avatar__text {
    color: var(--nl-success-text);
  }
  &.is-warning .nl-avatar__text {
    color: var(--nl-warning-text);
  }
  &.is-danger .nl-avatar__text {
    color: var(--nl-danger-text);
  }
  &.is-purple .nl-avatar__text {
    color: var(--nl-purple-text);
  }
  &.is-info .nl-avatar__text {
    color: var(--nl-info-text);
  }
  &.is-neutral .nl-avatar__text {
    color: var(--nl-text-2);
  }
  &.is-inverse .nl-avatar__text {
    color: var(--nl-text-inverse);
  }
}
</style>
