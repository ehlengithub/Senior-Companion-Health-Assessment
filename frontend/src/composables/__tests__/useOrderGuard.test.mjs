import { describe, it, expect } from 'vitest'
import { ref, computed } from 'vue'
import { useOrderGuard, isStaleResponse, ORDER_SWITCHED_MESSAGE } from '../useOrderGuard'

/**
 * 订单页写操作守卫。
 *
 * 这段逻辑原先在四个视图里各写一遍（其中一处还多认 `progress.orderId`），
 * 而它是**纯函数**却长在 `.vue` 里 —— 只能靠 e2e 截图才能间接验证。
 */
describe('useOrderGuard · canAct', () => {
  it('展示中的订单与 URL 一致 → 可以操作', () => {
    const orderId = ref('1001')
    const order = ref({ id: 1001 })
    const { canAct } = useOrderGuard(orderId, () => order.value)

    expect(canAct()).toBe(true)
  })

  it('展示中的订单与 URL 不一致 → 拒绝（用户看着 A、记的却是 B 的账）', () => {
    const orderId = ref('1002')
    const order = ref({ id: 1001 })
    const { canAct } = useOrderGuard(orderId, () => order.value)

    expect(canAct()).toBe(false)
  })

  it('数字与字符串形式的同一个 id 视为一致（接口可能下发数字）', () => {
    const orderId = ref('1001')
    const order = ref({ id: 1001 })
    const { canAct } = useOrderGuard(orderId, () => order.value)

    expect(canAct()).toBe(true)
  })

  it('详情还没回来（展示值为 null）→ 放行，不把用户锁死在页面上', () => {
    const orderId = ref('1001')
    const order = ref(null)
    const { canAct } = useOrderGuard(orderId, () => order.value)

    expect(canAct()).toBe(true)
  })

  it('订单没有 id 字段（降级分支）→ 放行', () => {
    const orderId = ref('1001')
    const order = ref({ status: 'IN_SERVICE' })
    const { canAct } = useOrderGuard(orderId, () => order.value)

    expect(canAct()).toBe(true)
  })

  it('展示值可以来自进度快照的 orderId（打卡页的读法）', () => {
    const orderId = ref('1002')
    const progress = ref({ orderId: 1001 })
    const { canAct } = useOrderGuard(orderId, () => progress.value)

    expect(canAct()).toBe(false)
  })

  it('接受 computed 作为 orderId', () => {
    const route = ref({ params: { id: '1002' } })
    const orderId = computed(() => route.value.params.id)
    const order = ref({ id: 1001 })
    const { canAct } = useOrderGuard(orderId, () => order.value)

    expect(canAct()).toBe(false)
  })

  it('orderId 为空（路由异常）时展示值也空 → 放行', () => {
    const orderId = ref(null)
    const order = ref(null)
    const { canAct } = useOrderGuard(orderId, () => order.value)

    expect(canAct()).toBe(true)
  })
})

describe('useOrderGuard · 提示文案', () => {
  it('四个视图原来硬编码的同一句文案只保留一份', () => {
    expect(ORDER_SWITCHED_MESSAGE).toBe('页面已切换到其它订单，请刷新后重试')
  })
})

describe('isStaleResponse · 陈旧响应丢弃', () => {
  it('请求出发的订单与当前订单不同 → 应丢弃', () => {
    expect(isStaleResponse('1001', '1002')).toBe(true)
  })

  it('同一个订单 → 不丢弃', () => {
    expect(isStaleResponse('1001', '1001')).toBe(false)
    expect(isStaleResponse(1001, '1001')).toBe(false)
  })

  it('任一侧为空 → 不丢弃（没有可比对的基准时宁可写进去）', () => {
    expect(isStaleResponse(null, '1001')).toBe(false)
    expect(isStaleResponse('1001', null)).toBe(false)
    expect(isStaleResponse(undefined, undefined)).toBe(false)
  })
})
