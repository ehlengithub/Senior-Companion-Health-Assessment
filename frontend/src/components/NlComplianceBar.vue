<script setup>
/**
 * NlComplianceBar · 页面级常驻免责条（《设计定位》v1.0 §5.2 / §8）
 *
 * 规范要求：常驻、**浅琥珀底 #FFF4E0 + 琥珀字**、字号 ≥13、
 * 附「了解更多」链接、不被底部卡片遮挡。
 *
 * 为什么是琥珀而不是主色浅底：
 *   免责条是「提示」而非「品牌」信息，用会随角色变色的 --nl-primary-ghost
 *   会让同一句免责声明在四端长得不一样；琥珀属于 §2.3 的「待核对/警示」语义，
 *   与状态色同源、不随角色漂移。文字用 --nl-state-warn（#8A5A00），
 *   在其浅底上实测 5.44:1，满足 AA。
 *
 * ⚠️ 合规红线：文案只能表述「提醒与记录」，不得出现诊断、建议、剂量类表述。
 */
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
</script>

<template>
  <footer class="nl-compliance" role="note">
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
  </footer>
</template>

<style scoped lang="scss">
@use '@/styles/variables.scss' as *;

.nl-compliance {
  position: sticky;
  bottom: 0;
  z-index: 5;
  display: flex;
  align-items: center;
  gap: var(--nl-space-2);
  padding: var(--nl-space-3) var(--nl-gutter);
  padding-bottom: calc(var(--nl-space-3) + env(safe-area-inset-bottom, 0));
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
}
</style>
