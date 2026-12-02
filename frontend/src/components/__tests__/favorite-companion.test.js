/**
 * V3.9 常用陪诊员收藏 · 前端单测
 *
 * 锁四件事：
 *
 * 1) **三态**：Loading（骨架）/ Empty（没收藏过，给行动引导）/ Error（可重试）——
 *    单块失败只降级本卡，不牵连页面其余部分。
 * 2) **不可接单的收藏「保留但灰显」**：这是本功能的硬口径 —— 休息中与健康证过期
 *    都是临时状态，服务端不自动删、前端也不能假装它不存在。
 * 3) **合规文案**：不得出现「已指派 / 已分配 / 自动派单 / 系统已锁定」
 *    （ADR-0016 决策 4）。收藏只是推荐优先级，不是派单承诺。
 * 4) **消歧不靠手机号**：用服务区域 + 评分 + 「服务过本老人 N 单」三项，
 *    与 docs/api/02-elder-family.md §5「不返回联系电话」的公开资料口径一致。
 */
import { describe, expect, it, vi, beforeEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { nextTick } from 'vue'

const listFavoriteCompanionsMock = vi.fn()
const removeFavoriteCompanionMock = vi.fn()

vi.mock('@/api/user', () => ({
  listFavoriteCompanions: (...a) => listFavoriteCompanionsMock(...a),
  removeFavoriteCompanion: (...a) => removeFavoriteCompanionMock(...a),
  addFavoriteCompanion: () => Promise.resolve([])
}))

vi.mock('element-plus', async () => {
  const actual = await vi.importActual('element-plus')
  return {
    ...actual,
    ElMessage: { success: vi.fn(), error: vi.fn(), warning: vi.fn() }
  }
})

const { default: FavoriteCompanionCard } = await import('@/components/FavoriteCompanionCard.vue')

const ElButtonStub = {
  props: ['type', 'link', 'size', 'loading', 'disabled'],
  template: '<button class="el-button-stub" @click="$emit(\'click\')"><slot /></button>'
}

const GLOBAL_STUBS = {
  ElButton: ElButtonStub,
  'el-button': ElButtonStub
}

/* ---------------- 夹具 ---------------- */

const PRIMARY_ITEM = {
  companionId: 301,
  companionName: '李*军',
  serviceArea: '海口市美兰区',
  score: '4.80',
  orderCount: 37,
  servedThisElderCount: 4,
  level: 'PRIMARY',
  levelLabel: '指定为专属',
  available: true,
  unavailableReason: null
}

const FAVORITE_ITEM = {
  companionId: 302,
  companionName: '王*梅',
  serviceArea: '海口市龙华区',
  score: '4.09',
  orderCount: 21,
  servedThisElderCount: 0,
  level: 'FAVORITE',
  levelLabel: '收藏为常用',
  available: true,
  unavailableReason: null
}

const UNAVAILABLE_ITEM = {
  companionId: 303,
  companionName: '赵*强',
  serviceArea: '海口市秀英区',
  score: '4.18',
  orderCount: 24,
  servedThisElderCount: 2,
  level: 'FAVORITE',
  levelLabel: '收藏为常用',
  available: false,
  unavailableReason: '该陪诊员当前休息中，暂不接单'
}

async function mountCard(props = {}) {
  const wrapper = mount(FavoriteCompanionCard, {
    props: { elderId: 401, ...props },
    global: { stubs: GLOBAL_STUBS }
  })
  await flushPromises()
  await nextTick()
  return wrapper
}

beforeEach(() => {
  listFavoriteCompanionsMock.mockReset().mockResolvedValue([])
  removeFavoriteCompanionMock.mockReset().mockResolvedValue([])
})

/* ================================================================== *
 * 1 · 数据与三态
 * ================================================================== */

describe('常用陪诊员卡片 · 数据与三态', () => {
  it('渲染脱敏姓名 + 服务区域 + 评分 + 「服务过本老人 N 单」', async () => {
    listFavoriteCompanionsMock.mockResolvedValue([PRIMARY_ITEM])
    const wrapper = await mountCard()
    const text = wrapper.text()

    expect(text).toContain('李*军')
    expect(text).toContain('海口市美兰区')
    expect(text).toContain('评分 4.80')
    expect(text).toContain('服务过本老人 4 单')
    expect(text).toContain('指定为专属')
    expect(text).toContain('共 1 位')
  })

  it('没有收藏时走空态，并给出「在订单详情收藏」的行动引导', async () => {
    const wrapper = await mountCard()
    const text = wrapper.text()
    expect(text).toContain('还没有收藏陪诊员')
    expect(text).toContain('收藏')
    expect(wrapper.findAll('.fav__item').length).toBe(0)
  })

  it('接口失败走错误态，且带「重试」按钮（不是把失败画成空态）', async () => {
    listFavoriteCompanionsMock.mockRejectedValue(new Error('boom'))
    const wrapper = await mountCard()
    const text = wrapper.text()
    expect(text).toContain('常用陪诊员加载失败')
    expect(text).toContain('重试')
    // 空态文案不得出现：加载失败 ≠ 没有收藏
    expect(text).not.toContain('还没有收藏陪诊员')
  })

  it('elderId 为空时不发请求（首页「当前就诊人」可能还没就绪）', async () => {
    await mountCard({ elderId: null })
    expect(listFavoriteCompanionsMock).not.toHaveBeenCalled()
  })

  it('limit 生效：超过上限只渲染前 N 条，但「共 N 位」仍是总数', async () => {
    listFavoriteCompanionsMock.mockResolvedValue([PRIMARY_ITEM, FAVORITE_ITEM, UNAVAILABLE_ITEM])
    const wrapper = await mountCard({ limit: 2 })
    expect(wrapper.findAll('.fav__item').length).toBe(2)
    expect(wrapper.text()).toContain('共 3 位')
  })
})

/* ================================================================== *
 * 2 · 不可接单：保留但灰显
 * ================================================================== */

describe('常用陪诊员卡片 · 不可接单的收藏保留并标注', () => {
  it('available=false 的行仍渲染，带 is-off 类与服务端给的原因', async () => {
    listFavoriteCompanionsMock.mockResolvedValue([UNAVAILABLE_ITEM])
    const wrapper = await mountCard()

    const items = wrapper.findAll('.fav__item')
    expect(items.length).toBe(1)
    expect(items[0].classes()).toContain('is-off')
    expect(wrapper.text()).toContain('该陪诊员当前休息中，暂不接单')
  })

  it('服务端没给原因时用兜底文案，不出现空白提示', async () => {
    listFavoriteCompanionsMock.mockResolvedValue([
      { ...UNAVAILABLE_ITEM, unavailableReason: null }
    ])
    const wrapper = await mountCard()
    expect(wrapper.text()).toContain('该陪诊员当前无法接单')
  })

  it('可接单的行不带 unavailableReason，也不该被灰显', async () => {
    listFavoriteCompanionsMock.mockResolvedValue([PRIMARY_ITEM])
    const wrapper = await mountCard()
    expect(wrapper.findAll('.fav__item')[0].classes()).not.toContain('is-off')
    expect(wrapper.text()).not.toContain('暂不接单')
  })
})

/* ================================================================== *
 * 3 · 取消收藏
 * ================================================================== */

describe('常用陪诊员卡片 · 取消收藏', () => {
  it('取消成功后用后端返回的名单回填（不本地删一条了事）', async () => {
    listFavoriteCompanionsMock.mockResolvedValue([PRIMARY_ITEM, FAVORITE_ITEM])
    // 后端幂等语义：返回更新后的完整名单
    removeFavoriteCompanionMock.mockResolvedValue([FAVORITE_ITEM])

    const wrapper = await mountCard()
    expect(wrapper.findAll('.fav__item').length).toBe(2)

    await wrapper.findAll('.fav__item')[0].find('button').trigger('click')
    await flushPromises()

    expect(removeFavoriteCompanionMock).toHaveBeenCalledWith(401, 301)
    const items = wrapper.findAll('.fav__item')
    expect(items.length).toBe(1)
    expect(wrapper.text()).toContain('王*梅')
    expect(wrapper.text()).not.toContain('李*军')
  })

  it('取消失败时**不本地删除**（避免「界面删了但库里还在」的错觉）', async () => {
    listFavoriteCompanionsMock.mockResolvedValue([PRIMARY_ITEM])
    removeFavoriteCompanionMock.mockRejectedValue(new Error('network'))

    const wrapper = await mountCard()
    await wrapper.find('.fav__item button').trigger('click')
    await flushPromises()

    expect(wrapper.findAll('.fav__item').length).toBe(1)
    expect(wrapper.text()).toContain('李*军')
  })

  it('removable=false 时不渲染取消按钮（只读场景）', async () => {
    listFavoriteCompanionsMock.mockResolvedValue([PRIMARY_ITEM])
    const wrapper = await mountCard({ removable: false })
    expect(wrapper.findAll('.fav__item').length).toBe(1)
    expect(wrapper.find('.fav__item button').exists()).toBe(false)
  })

  it('空态必须有下一步动作（interaction-checklist §4.4）', async () => {
    const wrapper = await mountCard()
    // action-text 交给 NlEmpty 渲染，槽位文本应当在页面上出现
    expect(wrapper.text()).toContain('去我的订单')
  })
})

/* ================================================================== *
 * 4 · 合规红线
 * ================================================================== */

describe('常用陪诊员卡片 · 合规文案', () => {
  const FORBIDDEN = ['已指派', '已分配', '自动派单', '系统已锁定', '已为您锁定']

  it('渲染文本不含任何暗示派单的表述', async () => {
    listFavoriteCompanionsMock.mockResolvedValue([PRIMARY_ITEM, UNAVAILABLE_ITEM])
    const wrapper = await mountCard()
    const text = wrapper.text()
    for (const word of FORBIDDEN) {
      expect(text).not.toContain(word)
    }
  })

  it('必须写明「最终仍由陪诊员本人确认接单」', async () => {
    listFavoriteCompanionsMock.mockResolvedValue([PRIMARY_ITEM])
    const wrapper = await mountCard()
    expect(wrapper.text()).toContain('最终仍由陪诊员本人确认接单')
  })

  it('不展示任何联系方式（后端本就不给手机号）', async () => {
    listFavoriteCompanionsMock.mockResolvedValue([PRIMARY_ITEM])
    const wrapper = await mountCard()
    const text = wrapper.text()
    // 手机号脱敏形态 / 完整手机号都不该出现
    expect(text).not.toMatch(/\d{3}\*{4}\d{4}/)
    expect(text).not.toMatch(/1[3-9]\d{9}/)
    expect(text).not.toContain('联系')
  })
})
