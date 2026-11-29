<script setup>
/**
 * NlAuthBrand · 登录 / 注册 / 找回密码三页共用的品牌块（M-01 / M-02 / M-03）
 *
 * - 心形渐变 logo 的**单一来源**（原先内联在 login/index.vue，三页统一视觉后抽出）
 * - 标题 / 标语走默认插槽：默认文案适合 register / forget；
 *   登录页需要保住 e2e 依赖的 `.login__title` 类名，用插槽注入自己的 h1
 * - 默认标题用 <p> 而非 heading：register / forget 在 NlDesktopShell 里已有
 *   页面级 h1（nl-desktop-shell__title），品牌名再占 h1 会造成双 h1
 *
 * 登录页桌面分栏把品牌块反白（白底 logo 盒 + 主色心形）：断点属于页面，
 * 由 login 页的 ≥768px 媒体查询对 __logo / __heart / __eyes 做 :deep 覆盖，
 * 本组件不感知布局形态。
 */
defineProps({
  /** logo 边长 px：登录页 64（默认），register / forget 48 */
  size: { type: Number, default: 64 }
})
</script>

<template>
  <div class="nl-auth-brand">
    <div class="nl-auth-brand__logo" :style="{ width: `${size}px`, height: `${size}px` }">
      <svg viewBox="0 0 32 32" fill="none" xmlns="http://www.w3.org/2000/svg" aria-hidden="true">
        <path
          class="nl-auth-brand__heart"
          d="M16 28S4 20 4 12.5C4 8 7.5 4.5 11 4.5c1.7 0 3.6.7 5 2.7 1.4-2 3.3-2.7 5-2.7 3.5 0 7 3.5 7 8C28 20 16 28 16 28z"
        />
        <!-- 心形"眼睛"透出 logo 底色：fill/stroke 的**表现属性**不支持 var()，
             必须走 CSS 属性（class + scoped style）才能引用令牌 -->
        <path
          class="nl-auth-brand__eyes"
          d="M9 14h4M19 14h4"
          stroke-width="1.5"
          stroke-linecap="round"
        />
      </svg>
    </div>
    <slot name="title">
      <p class="nl-auth-brand__title">银龄伴诊</p>
    </slot>
    <slot name="slogan">
      <p class="nl-auth-brand__slogan">让每一次就医，都有温暖的陪伴</p>
    </slot>
  </div>
</template>

<style scoped lang="scss">
@use '@/styles/variables.scss' as *;

.nl-auth-brand {
  display: flex;
  flex-direction: column;
  align-items: center;
  text-align: center;

  &__logo {
    display: inline-flex;
    flex-shrink: 0;
    align-items: center;
    justify-content: center;
    background: var(--nl-primary-gradient);
    border-radius: var(--nl-radius-sheet);

    svg {
      width: 56%;
      height: 56%;
    }
  }

  /* 默认（浅底）形态：白色心形 + 眼睛透出主色，与原 login 内联版完全一致 */
  &__heart {
    fill: var(--nl-text-inverse);
  }

  &__eyes {
    stroke: var(--nl-primary);
  }

  &__title {
    margin: var(--nl-space-3) 0 0;
    font-size: var(--nl-font-display);
    line-height: var(--nl-lh-display);
    font-weight: 700;
    letter-spacing: 1px;
    color: var(--nl-text-1);
  }

  &__slogan {
    margin: var(--nl-space-1) 0 0;
    font-size: var(--nl-font-caption);
    line-height: var(--nl-lh-caption);
    color: var(--nl-text-2);
    letter-spacing: 0.5px;
  }
}
</style>
