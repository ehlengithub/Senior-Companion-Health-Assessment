<script setup>
/**
 * NlAdminTable · admin 端通用表格组件（desktop-adapt-v2 T-02）
 *
 * 依据：`docs/spec/desktop-adapt-v2.md` §4.1 + ticket 02
 *
 * 双形态：按 `useResponsive().isLg` 自动选
 *   isLg   (≥1280) → el-table + el-table-column 全列展示
 *   否则            → 卡片列表,字段按 `mobileFields` 顺序渲染,操作 slot 在卡片底部
 *
 * ## Props
 *
 * - data        : Array<Row>           表格数据
 * - columns     : Array<Column>        列定义,desktop 与 mobile 共用
 *     { key, label, width?, minWidth?, align?, formatter?, clamp? }
 *     clamp   : number  可选。默认渲染的单元格文本限 N 行,超出省略（原生 title 悬浮看全文）。
 *                 适用「投诉理由 / 反馈内容」这类无上限长文本 —— 不钳制时一行 600 字的投诉
 *                 会把行高顶到几百 px,溢出时 minWidth 列还会被钉在最小宽度变成细长条
 *                 （2026-11-30 投诉管理页实测）。自定义 cell-<key> 插槽不消费该选项。
 * - mobileFields: Array<string=key>    移动卡片要展示的字段（key 顺序即卡片顺序）
 * - rowKey      : string               行唯一键字段名,默认 'id'
 * - emptyText   : string               空态文案
 * - fill         : boolean              是否纵向铺满父容器（el-table height="100%"，
 *                                       表头固定、表体内部滚动；父容器需有确定高度）
 * - actionWidth : number|string         操作列宽度，默认 140
 *                                       （两个 text 按钮如「处理 + 查看沟通记录」自然宽约
 *                                       164px,会换行 —— 调用方按按钮组合传 170）
 *
 * ## Slots
 *
 * - cell-<key>  : 自定义单元格渲染(例:status chip)
 *                 桌面列 / 移动卡片共用,减少重复声明
 * - actions     : 操作按钮组
 *                 桌面放最右列（fixed="right",见下方样式区说明）、移动放卡片底部
 */
import { computed } from 'vue'
import { useResponsive } from '@/composables/useResponsive'
import NlEmpty from './NlEmpty.vue'

const props = defineProps({
  data: { type: Array, required: true },
  columns: { type: Array, required: true },
  mobileFields: { type: Array, default: () => [] },
  rowKey: { type: String, default: 'id' },
  emptyText: { type: String, default: '暂无数据' },
  fill: { type: Boolean, default: false },
  actionWidth: { type: [String, Number], default: 140 }
})

const { isLg } = useResponsive()

/** 桌面形态:columns 原样
 *  移动形态:从 columns 按 mobileFields 顺序取子集 */
const desktopColumns = computed(() => props.columns)
const mobileColumns = computed(() => {
  const map = new Map(props.columns.map((c) => [c.key, c]))
  return props.mobileFields.map((k) => map.get(k)).filter(Boolean)
})

/** 格式化单个单元格（formatter 优先，否则原值） */
function formatCell(col, row) {
  if (typeof col.formatter === 'function') return col.formatter(row[col.key], row)
  return row[col.key]
}

/** clamp 单元格的悬浮全文（formatter 后的文本；null/undefined 落空串避免 title="undefined"） */
function clampTitle(col, row) {
  return String(formatCell(col, row) ?? '')
}
</script>

<template>
  <div class="nl-admin-table">
    <!-- ==================== Desktop · el-table 形态（≥1280） ==================== -->
    <div v-if="isLg" class="nl-admin-table__desktop">
      <el-table :data="data" :row-key="rowKey" :height="fill ? '100%' : undefined" stripe>
        <el-table-column
          v-for="col in desktopColumns"
          :key="col.key"
          :prop="col.key"
          :label="col.label"
          :width="col.width"
          :min-width="col.minWidth"
          :align="col.align"
        >
          <template #default="{ row }">
            <slot :name="`cell-${col.key}`" :row="row" :col="col">
              <!-- clamp:长文本列（投诉理由 / 反馈内容）限 N 行,title 悬浮看全文 -->
              <span
                v-if="col.clamp"
                class="nl-admin-table__clamp"
                :style="{ '-webkit-line-clamp': col.clamp }"
                :title="clampTitle(col, row)"
              >{{ formatCell(col, row) }}</span>
              <template v-else>{{ formatCell(col, row) }}</template>
            </slot>
          </template>
        </el-table-column>
        <!-- 操作列：fixed="right" —— 列宽总和超过容器时（列宽 940~1250 vs
             1440×900 基准下容器仅 ~1124）,不 fixed 的操作列会被整体推出可视区,
             「查看沟通记录」只剩一条缝且无法滚动到；fixed 后任何 ≥1280 宽度都可达 -->
        <el-table-column
          v-if="$slots.actions"
          label="操作"
          :width="actionWidth"
          align="right"
          fixed="right"
        >
          <template #default="{ row }">
            <slot name="actions" :row="row" />
          </template>
        </el-table-column>
      </el-table>
    </div>

    <!-- ==================== Mobile · 卡片列表形态（<1280） ==================== -->
    <ol v-else class="nl-admin-table__cards">
      <li
        v-if="!data.length"
        class="nl-admin-table__empty"
      >
        <NlEmpty type="empty" :title="emptyText" />
      </li>
      <li
        v-for="row in data"
        v-else
        :key="row[rowKey]"
        class="nl-admin-table__card"
      >
        <div class="nl-admin-table__card-fields">
          <div v-for="col in mobileColumns" :key="col.key" class="nl-admin-table__card-field">
            <span class="nl-admin-table__card-label">{{ col.label }}</span>
            <span class="nl-admin-table__card-value">
              <slot :name="`cell-${col.key}`" :row="row" :col="col">
                <span
                  v-if="col.clamp"
                  class="nl-admin-table__clamp"
                  :style="{ '-webkit-line-clamp': col.clamp }"
                  :title="clampTitle(col, row)"
                >{{ formatCell(col, row) }}</span>
                <template v-else>{{ formatCell(col, row) }}</template>
              </slot>
            </span>
          </div>
        </div>
        <div v-if="$slots.actions" class="nl-admin-table__card-actions">
          <slot name="actions" :row="row" />
        </div>
      </li>
    </ol>
  </div>
</template>

<style scoped lang="scss">
@use '@/styles/variables.scss' as *;

.nl-admin-table {
  &__cards {
    padding: 0;
    margin: 0;
    list-style: none;
  }

  &__card {
    padding: $nl-space-3;
    margin-bottom: $nl-space-3;
    background: var(--nl-bg-card);
    border: 1px solid var(--nl-border);
    border-radius: $nl-radius-card;
  }

  &__card-fields {
    display: flex;
    flex-direction: column;
    gap: $nl-space-2;
  }

  &__card-field {
    display: flex;
    gap: $nl-space-2;
    align-items: baseline;
    font-size: var(--nl-font-body);
  }

  &__card-label {
    flex-shrink: 0;
    width: 72px;
    font-size: var(--nl-font-caption);
    color: var(--nl-text-2);
  }

  &__card-value {
    flex: 1;
    color: var(--nl-text-1);
  }

  &__card-actions {
    display: flex;
    gap: $nl-space-2;
    align-items: center;
    padding-top: $nl-space-2;
    margin-top: $nl-space-2;
    border-top: 1px dashed var(--nl-divider);
  }

  /*
   * 窄屏形态（<768px）下，卡片底部的操作按钮是这一行**唯一**的操作入口，
   * 而 Element Plus 的 text 型小按钮只有 24px —— 手指点不准。
   * 这里补到 44px（与 index.scss 里 F4 兜底同口径）。
   *
   * ⚠️ 必须用 :deep()：这些按钮来自各 admin view 的 actions 插槽，
   *    插槽内容保留**调用方**的作用域，本组件的 scoped 选择器打不中它。
   * ⚠️ 桌面形态（≥1280）走 el-table，表格操作列维持 EP 默认的 24px：
   *    EP 的 .el-table .cell 带 overflow: hidden，任何「不撑行高的外扩」
   *    都会被裁掉（命中区一起裁），真要提到 32px 只能让整表行高 +8px。
   */
  @media (max-width: 767px) {
    &__card-actions :deep(.el-button) {
      min-height: 44px;
    }
  }

  &__empty {
    list-style: none;
  }

  /* clamp 单元格：N 行封顶（行数由内联 -webkit-line-clamp 控制）,
     配合原生 title 悬浮看全文;超长英文串也要能折行 */
  &__clamp {
    display: -webkit-box;
    overflow: hidden;
    word-break: break-word;
    -webkit-box-orient: vertical;
  }

  /*
   * 横向溢出时让 EP 的横向滚动条常显（2026-11-30 投诉管理页实测）。
   *
   * 背景：列宽总和（各页 940~1250px）大于容器宽（1440×900 基准下仅 ~1124）时,
   * el-table 进入横向滚动模式,而 EP 的 Bar 组件 v-show 控制（不悬停时 inline
   * display:none）+ 条贴表格底部 —— 高表格下整条在视口外,用户没有任何可发现的
   * 横滚入口,表现为「操作按钮被裁掉且无法左右滑动」。
   *
   * 信号选择：挂载/布局后 EP 会在 .el-table 根上响应式维护
   * `el-table--scrollable-x`（table.vue 模板直接绑 layout.scrollX.value）,
   * 是「横向可滚」的官方真源 —— 比自研 ResizeObserver 时序探测可靠
   * （后者在 1440 首载/侧栏状态漂移下反复漏检,已回退）。
   * inline 的 display:none 只能靠 !important 压过;只在可滚时生效,
   * 不溢出的表格不会多出一条灰杠。
   */
  :deep(.el-table--scrollable-x) {
    .el-scrollbar__bar.is-horizontal {
      display: block !important;
      opacity: 1 !important;
    }
  }
}
</style>