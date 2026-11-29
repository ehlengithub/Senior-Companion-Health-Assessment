/**
 * 角色主题绑定（《设计定位》v1.0 §2.1 / §6）
 *
 * 把当前登录角色写到 `<html data-role="...">`，由 `styles/index.scss` 里的
 * `html[data-role='X']` 规则把 `--nl-primary` 等令牌切到该端主色。
 *
 * 为什么用 data 属性而不是 class：
 *   ① 语义明确，DevTools 里一眼看出当前角色；
 *   ② 与 `elderly-mode` 的 class 天然正交 —— 老人模式是「字号档位」，
 *      角色主题是「品牌色」，两者可以同时成立（例如家属端开大字模式仍是蓝色）；
 *   ③ 不参与 Element Plus 的选择器匹配，不会意外影响组件内部样式。
 *
 * 未登录 / 未知角色时不写属性，自动落回 `:root` 的家属端蓝（默认主色）。
 */

const ROLE_ATTR = 'data-role'

/** 与后端 RoleConstants、store/modules/user.js 的 ROLES 保持一致 */
const KNOWN_ROLES = ['FAMILY', 'ELDER', 'COMPANION', 'ADMIN']

/**
 * 应用角色主题。
 *
 * @param {string} [role] 后端下发的角色枚举；空值 / 未知值会移除属性
 */
export function applyRoleTheme(role) {
  if (typeof document === 'undefined') return
  const root = document.documentElement

  if (role && KNOWN_ROLES.includes(role)) {
    // 先比较再写，避免每次路由跳转都触发一次无意义的属性变更（省掉样式重算）
    if (root.getAttribute(ROLE_ATTR) !== role) {
      root.setAttribute(ROLE_ATTR, role)
    }
    return
  }

  if (root.hasAttribute(ROLE_ATTR)) {
    root.removeAttribute(ROLE_ATTR)
  }
}

/** 当前生效的角色主题（调试与 E2E 断言用） */
export function getAppliedRole() {
  if (typeof document === 'undefined') return ''
  return document.documentElement.getAttribute(ROLE_ATTR) || ''
}

export { KNOWN_ROLES }
