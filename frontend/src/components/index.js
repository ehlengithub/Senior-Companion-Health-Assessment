/**
 * 组件库统一出口
 * 与 docs/design/design.md §3 / §7 命名约定一致：以 nl- 前缀
 */
export { default as NlCard } from './NlCard.vue'
export { default as NlStatusChip } from './NlStatusChip.vue'
export { default as NlListRow } from './NlListRow.vue'
export { default as NlEmpty } from './NlEmpty.vue'
export { default as NlSkeleton } from './NlSkeleton.vue'
export { default as NlStatusBar } from './NlStatusBar.vue'
export { default as NlNavBar } from './NlNavBar.vue'
export { default as NlTabBar } from './NlTabBar.vue'
export { default as NlAppTabBar } from './NlAppTabBar.vue'
export { default as NlStepHeader } from './NlStepHeader.vue'
export { default as NlSection } from './NlSection.vue'
export { default as NlComplianceBar } from './NlComplianceBar.vue'
export { default as NlNoticeBar } from './NlNoticeBar.vue'
export { default as NlAvatar } from './NlAvatar.vue'
export { default as NlIconBox } from './NlIconBox.vue'
export { default as NlTimeline } from './NlTimeline.vue'
export { default as NlMapPanel } from './NlMapPanel.vue'
export { default as NlReceiptCard } from './NlReceiptCard.vue'
export { default as NlPhoneShell } from './NlPhoneShell.vue'
export { default as NlDesktopShell } from './NlDesktopShell.vue'
export { default as NlPageShell } from './NlPageShell.vue'
export { default as NlMobileOnlyNotice } from './NlMobileOnlyNotice.vue'
export { default as NlUserMenu } from './NlUserMenu.vue'
export { default as NlMobileOnlyPage } from './NlMobileOnlyPage.vue'
export { default as NlAdminTable } from './NlAdminTable.vue'
export { default as NlAuthBrand } from './NlAuthBrand.vue'
// ⚠️ 下面两个是**死组件**（0 引用，仅此处导出）：不要在新页面里用。
//    删除属红线操作，需单独授权 —— 见 docs/plan/ui-rework.md「范围外 · 死代码清理」。
export { default as PagePlaceholder } from './PagePlaceholder.vue'
export { default as ModulePlaceholder } from './ModulePlaceholder.vue'
