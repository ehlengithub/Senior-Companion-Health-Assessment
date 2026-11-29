/**
 * 角色主题绑定单测（utils/theme.js）
 *
 * 《设计定位》v1.0 §2.1：四端各有一个主色，靠 `<html data-role="...">` 切换，
 * 业务组件只写 `var(--nl-primary)`，不必判断角色。
 *
 * 这个文件测两件事：
 *
 *   1. **属性写入 / 移除的行为** —— 登录、登出、切号都要能正确切主题；
 *   2. **未知角色不许静默上色** —— 落回 `:root` 的家属端蓝，而不是留下上个角色的颜色。
 *
 * ⚠️ **角色集合与后端的一致性不在这里测**：那是**跨语言**检查（Java ↔ JS），
 *   属于静态门禁的活（`tools/ai_flow/gate_check.py --only role-codes`），
 *   与错误码双向一致、页面编号双向一致同一套机制。前端单测只管前端自己的事，
 *   不去读仓库外的文件布局（前端 job 将来单独部署时会断）。
 *   本文件里只留一条**同语言**的对照：与 store/modules/user.js 的 ROLES 一致。
 */
import { describe, expect, it, beforeEach, vi } from 'vitest'
import { readFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { applyRoleTheme, getAppliedRole, KNOWN_ROLES } from '@/utils/theme'

const here = dirname(fileURLToPath(import.meta.url))

describe('applyRoleTheme · 属性写入与移除', () => {
  beforeEach(() => {
    document.documentElement.removeAttribute('data-role')
  })

  it('已知角色写入 data-role 属性', () => {
    applyRoleTheme('FAMILY')
    expect(document.documentElement.getAttribute('data-role')).toBe('FAMILY')
  })

  it('四个已知角色都能写（逐个断言，不靠循环隐去漏测）', () => {
    for (const role of ['FAMILY', 'ELDER', 'COMPANION', 'ADMIN']) {
      applyRoleTheme(role)
      expect(getAppliedRole()).toBe(role)
    }
  })

  it('切角色会覆盖上一次的属性（切号 / 登出重登都靠这个）', () => {
    applyRoleTheme('ELDER')
    applyRoleTheme('ADMIN')
    expect(getAppliedRole()).toBe('ADMIN')
  })

  it('空值移除属性（登出后落回 :root 的默认主色）', () => {
    applyRoleTheme('FAMILY')
    applyRoleTheme('')
    expect(document.documentElement.hasAttribute('data-role')).toBe(false)
    expect(getAppliedRole()).toBe('')
  })

  it('null / undefined 也移除属性', () => {
    applyRoleTheme('FAMILY')
    applyRoleTheme(null)
    expect(document.documentElement.hasAttribute('data-role')).toBe(false)

    applyRoleTheme('FAMILY')
    applyRoleTheme(undefined)
    expect(document.documentElement.hasAttribute('data-role')).toBe(false)
  })

  it('未知角色移除属性 —— 不静默沿用上一个角色的颜色', () => {
    applyRoleTheme('ADMIN')
    applyRoleTheme('NOT_A_ROLE')
    expect(document.documentElement.hasAttribute('data-role')).toBe(false)
  })

  it('重复写同一个角色不会重复设置属性（省掉无意义的样式重算）', () => {
    const spy = vi.spyOn(document.documentElement, 'setAttribute')
    applyRoleTheme('FAMILY')
    applyRoleTheme('FAMILY')
    // 第二次值没变 → 不再调用 setAttribute
    expect(spy.mock.calls.filter((c) => c[0] === 'data-role').length).toBe(1)
    spy.mockRestore()
  })
})

describe('getAppliedRole · 读取当前生效角色', () => {
  beforeEach(() => {
    document.documentElement.removeAttribute('data-role')
  })

  it('没有属性时返回空串', () => {
    expect(getAppliedRole()).toBe('')
  })

  it('有属性时返回角色名', () => {
    applyRoleTheme('COMPANION')
    expect(getAppliedRole()).toBe('COMPANION')
  })
})

describe('角色集合 · 与前端 store 保持一致', () => {
  it('KNOWN_ROLES 与 store/modules/user.js 的 ROLES 完全一致', () => {
    // 两处都声称「四端角色」，后端一致性由静态门禁管（见文件头注释）
    const store = readFileSync(resolve(here, '..', '..', 'store', 'modules', 'user.js'), 'utf8')
    const m = store.match(/export const ROLES\s*=\s*\{([^}]*)\}/)
    expect(m, 'store 的 ROLES 没找到').not.toBeNull()
    const storeRoles = [...m[1].matchAll(/(\w+)\s*:/g)].map((x) => x[1]).sort()
    expect([...KNOWN_ROLES].sort()).toEqual(storeRoles)
  })

  it('四个角色一个不多一个不少（角色集合不该随功能增减）', () => {
    expect(KNOWN_ROLES.length).toBe(4)
  })
})
