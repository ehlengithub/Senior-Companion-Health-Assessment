<script setup>
/**
 * NlReceiptCard · 票据式凭证卡（《设计定位》v1.0 §5.3 / §1.1 原则二）
 *
 * 规范：白底、**顶部带编号**、**虚线分隔**、**右下角时间戳和「不可撤销」等审计标记**。
 * 用于打卡凭证、就诊小结、结算核对单。
 *
 * 为什么要单独做一个组件：
 *   §1.1「凭证可核对」要求关键节点带 **时间戳 / 编号 / 操作人**。这三样如果每页
 *   各画一遍，迟早有一页缺编号、另一页把时间放到左边、第三页忘了审计角标。
 *   票据的视觉语言（编号 + 虚线撕口 + 审计角）统一在这里，页面只负责提供数据。
 *
 * 设计要点：
 *   · 编号用等宽数字（tabular-nums），多张票据上下叠放时位数能对齐；
 *   · 虚线两侧各挖一个半圆缺口，做出「可撕下」的观感，比一条纯虚线更像凭证；
 *   · 审计标记用中性色而非红/绿 —— 它是「留痕」这一事实的描述，不是状态告警。
 */
import { computed } from 'vue'

const props = defineProps({
  /** 凭证编号（订单号 / 凭证号）。没有编号的卡片谈不上「可核对」 */
  no: { type: String, default: '' },
  /** 凭证类型，如「就诊小结」「打卡凭证」「结算核对单」 */
  title: { type: String, default: '' },
  /** 时间戳（已格式化，如 2026-11-29 13:10） */
  time: { type: String, default: '' },
  /** 操作人（打卡人 / 记录人） */
  operator: { type: String, default: '' },
  /** 审计标记，如 ['不可撤销']、['已留痕'] */
  marks: { type: Array, default: () => [] }
})

const markList = computed(() => (Array.isArray(props.marks) ? props.marks : []))
</script>

<template>
  <section class="nl-receipt">
    <header class="nl-receipt__head">
      <span v-if="no" class="nl-receipt__no is-num">{{ no }}</span>
      <span v-if="title" class="nl-receipt__title">{{ title }}</span>
    </header>

    <div class="nl-receipt__tear" aria-hidden="true" />

    <div class="nl-receipt__body">
      <slot />
    </div>

    <footer v-if="time || operator || markList.length" class="nl-receipt__foot">
      <span class="nl-receipt__who">
        <template v-if="operator">{{ operator }}</template>
      </span>
      <span class="nl-receipt__right">
        <span v-for="m in markList" :key="m" class="nl-receipt__mark">{{ m }}</span>
        <span v-if="time" class="nl-receipt__time is-num">{{ time }}</span>
      </span>
    </footer>
  </section>
</template>

<style scoped lang="scss">
@use '@/styles/variables.scss' as *;

.nl-receipt {
  overflow: hidden;
  background: var(--nl-bg-card);
  border: 1px solid var(--nl-border);
  border-radius: var(--nl-radius-card);

  &__head {
    display: flex;
    gap: var(--nl-space-2);
    align-items: baseline;
    padding: var(--nl-space-3) var(--nl-space-4);
  }

  /* 编号：等宽数字，多张叠放时位数对齐 */
  &__no {
    font-family: var(--nl-font-num);
    font-size: var(--nl-font-caption);
    font-weight: 600;
    color: var(--nl-text-2);
    letter-spacing: 0.3px;
    font-variant-numeric: tabular-nums;
  }

  &__title {
    margin-left: auto;
    font-size: var(--nl-font-h3);
    font-weight: 600;
    line-height: var(--nl-lh-h3);
    color: var(--nl-text-1);
  }

  /* 虚线撕口：两侧各挖一个半圆，做出「可撕下」的观感 */
  &__tear {
    position: relative;
    height: 0;
    border-top: 1px dashed var(--nl-border-strong);

    &::before,
    &::after {
      position: absolute;
      top: -6px;
      width: 12px;
      height: 12px;
      content: '';
      background: var(--nl-bg);
      border-radius: 50%;
    }

    &::before {
      left: -6px;
    }

    &::after {
      right: -6px;
    }
  }

  &__body {
    padding: var(--nl-space-4);
    font-size: var(--nl-font-body);
    line-height: var(--nl-lh-body);
    color: var(--nl-text-1);
  }

  &__foot {
    display: flex;
    gap: var(--nl-space-2);
    align-items: center;
    padding: var(--nl-space-2) var(--nl-space-4) var(--nl-space-3);
  }

  &__who {
    font-size: var(--nl-font-caption);
    line-height: var(--nl-lh-caption);
    color: var(--nl-text-3);
  }

  /* 时间戳与审计标记靠右下（§5.3） */
  &__right {
    display: flex;
    flex-wrap: wrap;
    gap: var(--nl-space-2);
    align-items: center;
    justify-content: flex-end;
    margin-left: auto;
  }

  &__mark {
    padding: 0 6px;
    font-size: var(--nl-font-caption);
    line-height: 20px;
    color: var(--nl-text-2);
    background: var(--nl-state-neutral-bg);
    border-radius: var(--nl-radius-sm);
  }

  &__time {
    font-family: var(--nl-font-num);
    font-size: var(--nl-font-caption);
    line-height: var(--nl-lh-caption);
    color: var(--nl-text-3);
    font-variant-numeric: tabular-nums;
  }
}
</style>
