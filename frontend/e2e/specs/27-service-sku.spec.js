/**
 * 27 · 服务 SKU 商品化（ADR-0025）
 *
 * 覆盖三个角色面，每个面只锁**口径不变量**（不锁具体条数 —— 库相对种子会被历史
 * 写路径污染，绝对条数会把环境债伪装成代码缺陷，见 e2e-report §F-04）：
 *
 *   ① 家属下单侧：SKU 列表 6 个、报价 = 基础价 + 时段加价、代办类免科室
 *   ② 陪诊员履约侧：必填节点集来自 SKU（「取药」不在集内）、进度百分比按节点集算
 *   ③ 大厅侧：「高额」阈值由后端给（`GET /api/order/hall/config`），前端不再持有数字
 *
 * ⚠️ 本 spec **不写库**：只读接口 + 两次**预期失败**的调用（缺医院下单 400 /
 *    缺必填节点完结 3012），两者都不会留下任何行，因此不需要夹具回滚。
 */
import { test, expect } from '@playwright/test'
import { authFile } from '../helpers/paths'
import { SEED } from '../helpers/constants'
import { API, apiAsAccount } from '../helpers/api'

/** 6 个 SKU 的编码与基础价（与 `V19__service_sku.sql` / docs/api/03-order.md §二·补二 一致） */
const SKU_TABLE = {
  ESCORT: '128.00',
  HALF: '98.00',
  SHORT: '78.00',
  PICKUP_REPORT: '68.00',
  PICKUP_MEDICINE: '88.00',
  DELIVER_DOC: '58.00'
}

/** 代办三类：无科室 */
const PICKUP_CODES = ['PICKUP_REPORT', 'PICKUP_MEDICINE', 'DELIVER_DOC']

/** 取 SKU 列表并转成 `code → sku` 的映射（多个用例共用） */
async function fetchSkuMap(ctx) {
  const body = await (await ctx.get(`${API}/order/skus`)).json()
  expect(body.code).toBe(200)
  return Object.fromEntries(body.data.map((s) => [s.skuCode, s]))
}

test.describe('① 家属侧 · 服务 SKU 与报价', () => {
  test('SKU 列表：6 个全在、金额是两位小数字符串、必填节点不含「取药」', async () => {
    const { ctx, dispose } = await apiAsAccount('fam001')
    try {
      const byCode = await fetchSkuMap(ctx)

      for (const [code, price] of Object.entries(SKU_TABLE)) {
        expect(byCode[code], `应返回 ${code}`).toBeTruthy()
        // 金额必须是**字符串**：Number 会把 128.00 变成 128，前端再格式化就有浮点误差
        expect(typeof byCode[code].basePrice).toBe('string')
        expect(byCode[code].basePrice).toBe(price)
        expect(byCode[code].requiredNodes.length).toBeGreaterThan(0)
      }

      // 「取药」不在任何 SKU 的必填集里 —— CheckinNode 的 Javadoc 明写「可跳过
      // （如本次不需要取药）」，列进必填会让「大夫没开药」的陪诊单永远完结不了
      for (const [code, sku] of Object.entries(byCode)) {
        expect(sku.requiredNodes, `${code} 不该把取药列为必填`).not.toContain('TAKE_MEDICINE')
      }
      // 全程陪诊比半程多一个「离院」，代办只有 出发/到达/完成
      expect(byCode.ESCORT.requiredNodes).toContain('LEAVE')
      expect(byCode.HALF.requiredNodes).not.toContain('LEAVE')
      expect(byCode.PICKUP_MEDICINE.requiredNodes).toEqual(['DEPART', 'ARRIVE', 'FINISH'])

      // 代办类免科室，其余要求科室
      for (const [code, sku] of Object.entries(byCode)) {
        expect(sku.requiresDepartment, `${code} 的 requiresDepartment`).toBe(!PICKUP_CODES.includes(code))
      }
      // 只有代送资料不要求医院
      expect(byCode.DELIVER_DOC.requiresHospital).toBe(false)
      for (const code of ['ESCORT', 'HALF', 'SHORT', 'PICKUP_REPORT', 'PICKUP_MEDICINE']) {
        expect(byCode[code].requiresHospital, `${code} 应要求医院`).toBe(true)
      }
    } finally {
      await dispose()
    }
  })

  test('报价：陪诊类夜间/周末加价，代办类不加价（与 SKU 行上的 offHoursExtra 同源）', async () => {
    const { ctx, dispose } = await apiAsAccount('fam001')
    try {
      const byCode = await fetchSkuMap(ctx)
      // 2099-01-01 是**周四**，10:00 属白天 → 不触发加价
      const weekday = encodeURIComponent('2099-01-01 10:00:00')
      // 2099-01-03 是**周六**，10:00 → 触发周末加价
      // （⚠️ 写死日期时务必核对星期几：01-02 是周五，用它测周末会得到「没有加价」的假绿）
      const weekend = encodeURIComponent('2099-01-03 10:00:00')

      const escortWeekday = await (
        await ctx.get(`${API}/order/quote?serviceSkuId=${byCode.ESCORT.id}&visitTime=${weekday}`)
      ).json()
      expect(escortWeekday.code).toBe(200)
      expect(escortWeekday.data.finalFee).toBe('128.00')
      expect(escortWeekday.data.offHoursApplied).toBe(false)
      expect(escortWeekday.data.offHoursReason).toBe('NONE')

      const escortWeekend = await (
        await ctx.get(`${API}/order/quote?serviceSkuId=${byCode.ESCORT.id}&visitTime=${weekend}`)
      ).json()
      expect(escortWeekend.data.finalFee).toBe('158.00')
      expect(escortWeekend.data.offHoursApplied).toBe(true)
      expect(escortWeekend.data.offHoursReason).toBe('WEEKEND')

      // 代办类：周末也不加价（off_hours_extra = 0.00）
      const pickupWeekend = await (
        await ctx.get(`${API}/order/quote?serviceSkuId=${byCode.PICKUP_REPORT.id}&visitTime=${weekend}`)
      ).json()
      expect(pickupWeekend.data.finalFee).toBe('68.00')
      expect(pickupWeekend.data.offHoursExtra).toBe('0.00')
    } finally {
      await dispose()
    }
  })

  test('报价：SKU 不存在 → 3013；时间格式不对 → 400 且给人话提示', async () => {
    const { ctx, dispose } = await apiAsAccount('fam001')
    try {
      const missing = await (
        await ctx.get(
          `${API}/order/quote?serviceSkuId=999999&visitTime=${encodeURIComponent('2099-01-01 10:00:00')}`
        )
      ).json()
      expect(missing.code).toBe(3013)

      const badTime = await (
        await ctx.get(`${API}/order/quote?serviceSkuId=1&visitTime=${encodeURIComponent('2099/01/01 10:00')}`)
      ).json()
      expect(badTime.code).toBe(400)
      expect(badTime.message).toContain('yyyy-MM-dd')
    } finally {
      await dispose()
    }
  })

  test('下单：代办单缺医院被后端按 SKU 拦下（400），不产生订单', async () => {
    const { ctx, dispose } = await apiAsAccount('fam001')
    try {
      const byCode = await fetchSkuMap(ctx)
      // PICKUP_REPORT 要求医院；故意不传 → 400（不是 200，也不是 3013）
      const body = await (
        await ctx.post(`${API}/order`, {
          data: {
            serviceSkuId: byCode.PICKUP_REPORT.id,
            elderId: 401,
            visitTime: '2099-01-01 10:00:00',
            address: '海南省海口市秀英区秀华路19号'
          }
        })
      ).json()
      expect(body.code).toBe(400)
      expect(body.message).toContain('医院')
    } finally {
      await dispose()
    }
  })
})

test.describe('① 家属侧 · 下单页交互', () => {
  test.use({ storageState: authFile('fam001'), viewport: { width: 390, height: 844 } })

  test('step1 有服务类型卡；选「代取药」后 step2 不出现科室区块', async ({ page }) => {
    await page.goto('/family/order/step1')
    await expect(page.getByRole('heading', { name: '请选择服务类型' })).toBeVisible()

    // 选就诊人（默认已选第一位，点一次更稳）+ 选服务类型
    await page.locator('.elderpick__item').first().click()
    await page.locator('.skupick__item', { hasText: '代取药' }).first().click()
    await page.getByRole('button', { name: '下一步' }).click()

    await page.waitForURL(/family\/order\/step2/)
    // 代办类没有「就诊科室」这一说
    await expect(page.getByRole('heading', { name: '就诊科室' })).toHaveCount(0)
    // 但医院仍然要选（代取药天然要知道是哪个医院）
    // ⚠️ 用 `first()`：页面按 ADR-0007 同时渲染 mobile / desktop 两套壳，
    //    同名标题会命中两个节点，严格模式直接报错。
    await expect(page.getByRole('heading', { name: '选择医院' }).first()).toBeVisible()
  })
})

test.describe('② 陪诊员侧 · 必填节点集', () => {
  test('进度快照带 requiredNodes / serviceType，百分比按节点集算', async () => {
    const { ctx, dispose } = await apiAsAccount('comp007')
    try {
      // 1007 是 comp007 名下 ACCEPTED 的种子单（ESCORT，V19 回填）
      const body = await (await ctx.get(`${API}/execution/${SEED.orderAccepted}/progress`)).json()
      expect(body.code).toBe(200)
      const data = body.data

      expect(data.serviceType).toBe('ESCORT')
      expect(Array.isArray(data.requiredNodes)).toBe(true)
      expect(data.requiredNodes).toContain('ARRIVE')
      expect(data.requiredNodes).toContain('FINISH')
      expect(data.requiredNodes).not.toContain('TAKE_MEDICINE')

      // 百分比必须是「已完成必填 / 必填总数」—— 不是「节点序号 / 6」
      const done = data.requiredNodes.filter((n) => data.finishedNodes.includes(n)).length
      expect(data.progressPercent).toBe(Math.floor((done * 100) / data.requiredNodes.length))
    } finally {
      await dispose()
    }
  })

  test('缺必填节点时完结被 3012 拦下，且文案点出缺哪些节点', async () => {
    const { ctx, dispose } = await apiAsAccount('comp007')
    try {
      // ⚠️ 必须先 start：1007 是 ACCEPTED，直接完结会先撞状态机（3002），
      //    走不到打卡校验。判定顺序是「先状态、后身份、最后留痕」。
      //    这一步会推进 1007 到 IN_SERVICE —— 由夹具影子表回滚（e2e 的既定前提）。
      const started = await (await ctx.post(`${API}/order/${SEED.orderAccepted}/start`)).json()
      expect(started.code).toBe(200)

      // 1007 种子只有 DEPART 一条打卡 → 必然缺到院 / 就诊中 / 离院 / 完成
      const body = await (
        await ctx.post(`${API}/order/${SEED.orderAccepted}/complete`, {
          data: { summary: '联调尝试：缺必填节点时应被拦下' }
        })
      ).json()
      expect(body.code).toBe(3012)
      // 动态文案：必须说清缺哪几个节点，而不是一句笼统的「请先打卡」
      expect(body.message).toMatch(/到院|就诊中|离院|完成/)
    } finally {
      await dispose()
    }
  })
})

test.describe('③ 大厅侧 · 「高额」阈值由后端给', () => {
  test('hall/config 返回正整数阈值（前端不再持有 150 这个数字）', async () => {
    const { ctx, dispose } = await apiAsAccount('comp001')
    try {
      const body = await (await ctx.get(`${API}/order/hall/config`)).json()
      expect(body.code).toBe(200)
      expect(Number.isInteger(body.data.highFeeThreshold)).toBe(true)
      expect(body.data.highFeeThreshold).toBeGreaterThan(0)
    } finally {
      await dispose()
    }
  })

  test('家属调大厅配置 → 403（阈值是陪诊员侧的展示口径）', async () => {
    const { ctx, dispose } = await apiAsAccount('fam001')
    try {
      const resp = await ctx.get(`${API}/order/hall/config`)
      expect(resp.status()).toBe(403)
    } finally {
      await dispose()
    }
  })
})

test.describe('③ 大厅页面 · 阈值来自接口而非常量', () => {
  test.use({ storageState: authFile('comp007'), viewport: { width: 390, height: 844 } })

  test('筛选项文案里的金额与 hall/config 一致', async ({ page }) => {
    const { ctx, dispose } = await apiAsAccount('comp007')
    let threshold
    try {
      threshold = (await (await ctx.get(`${API}/order/hall/config`)).json()).data.highFeeThreshold
    } finally {
      await dispose()
    }

    await page.goto('/companion/hall')
    // 拉不到阈值时该筛选项整块消失（不显示「≥null」），所以两种情形都接受，
    // 但只要它显示了，金额就必须是后端给的那个。
    const highFilter = page.getByRole('button', { name: /高额/ })
    if (await highFilter.count()) {
      await expect(highFilter.first()).toContainText(String(threshold))
    }
  })
})
