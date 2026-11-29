/**
 * 26 · 产品主页（landing）融合
 *
 * 用例依据：handoff-nianglin-landing-20261129 未决事项 #1（同域部署归属）+
 * FRONTEND_CONTRACT §13。
 *
 * 背景：landing 是 frontend/public/ 下的静态页（/landing/index.html），不在路由表里；
 * 未登录访问 / 由路由守卫用 window.location 整页跳出（守卫里 next({ path }) 会被
 * /:pathMatch 兜底路由拦去 404，这是刻意设计，别"修"回 next）。
 *
 * 本 spec 全部为游客上下文；landing 与登录页 / 法律页的渲染都不发业务接口请求，
 * 不依赖后端数据（与 01-auth 的 storageState 账号体系无交集）。
 */
import { test, expect } from '@playwright/test'
import { ROUTES } from '../helpers/constants'

test.describe('产品主页 landing（游客）', () => {
  test.use({ storageState: { cookies: [], origins: [] } })

  test('未登录访问 / → 整页跳转到产品主页', async ({ page }) => {
    // 守卫的重定向发生在首帧 JS 里，用 waitForURL 盯住落点，
    // 避免把中途被中断的导航误判为失败
    await Promise.all([page.waitForURL('**/landing/index.html'), page.goto('/')])
    await expect(page).toHaveTitle(/为父母预约的就医陪诊平台/)
    await expect(page.locator('#hero-h')).toContainText('为父母预约的')
    // 用户诉求：产品页上方导航栏给出登录等入口
    await expect(page.locator('.nav__actions a[href="/login"]')).toHaveText('登录')
    await expect(page.locator('.nav__actions a[href="/register"]')).toBeVisible()
  })

  test('产品主页导航「登录」→ 登录页（同域链接成立）', async ({ page }) => {
    await page.goto(ROUTES.landing)
    await page.locator('.nav__actions a[href="/login"]').click()
    await expect(page).toHaveURL((u) => u.pathname === ROUTES.login)
    await expect(page.locator('.login__title')).toHaveText('银龄伴诊')
  })

  test('产品主页 hero CTA「预约陪诊」链到注册页', async ({ page }) => {
    await page.goto(ROUTES.landing)
    await expect(page.locator('.hero a[href="/register"]')).toBeVisible()
  })

  test('游客可直接阅读服务协议与隐私政策（landing footer 直链成立）', async ({ page }) => {
    const cases = [
      [ROUTES.legalService, '服务协议'],
      [ROUTES.legalPrivacy, '隐私政策']
    ]
    for (const [route, title] of cases) {
      await page.goto(route)
      // 不被踢去登录页：URL 停在原位 + 正文渲染
      await expect(page).toHaveURL((u) => u.pathname === route)
      await expect(page.locator('.legal-page__intro h2')).toHaveText(title)
      await expect(page.locator('.legal-page')).toContainText(
        '银龄伴诊将持续以最小必要原则保护您的信息安全。'
      )
    }
    // 合规红线：服务协议正文必须保留"不做诊断"表述（AGENTS.md 0.1.1）
    await page.goto(ROUTES.legalService)
    await expect(page.locator('.legal-page')).toContainText(
      '平台不提供医疗诊断、处方开具或用药剂量建议'
    )
  })
})
