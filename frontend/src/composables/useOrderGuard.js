/**
 * 订单页的「展示中的订单」一致性守卫。
 *
 * ## 这段逻辑为什么需要抽出来
 *
 * 路由复用组件实例（`/order/1001` → `/order/1002`）时存在一个竞态窗口：
 * URL 已经换成 B，详情还没回来，页面显示的仍是 A。此时若执行写操作
 * （取消订单 / 打卡 / 提交评价），作用对象就会跑偏 —— 用户看到的是 A，
 * 记的却是 B 的账。
 *
 * 这条规则原先在四个视图里**逐字复制**了一遍：
 * `family/order-detail.vue`、`companion/execute.vue`、
 * `family/order-review.vue`、`family/order-complaint.vue`，
 * 连注释都是复制的（其中 `execute.vue` 那份还多认了一个 `progress.orderId`，
 * 于是四份的语义已经不一致了）。另外还有 28 处 `if (String(target) !== String(orderId.value)) return`
 * 的内联变体散在 try / catch / finally 里。
 *
 * 把「两个 id 相等」这条实现细节藏进模块之后，调用点只问**语义**：
 * 「我还能对当前展示的这单下手吗」。
 *
 * ## 为什么不直接复用 useOrderInfo
 *
 * `useOrderInfo` 是**读取**模块（拉订单 + 进度 + 打卡 + 陪诊员，含分块降级与
 * socket 生命周期）。四个订单页里只有聊天室真正需要那一整包。
 * 这个守卫是**写操作前置条件**，职责不同、依赖也更少 ——
 * 一个页面只做写操作（比如评价页）不该为了一个布尔判断去拉起四路接口。
 *
 * 两个模块可以叠加使用，但不互相依赖。
 */

/**
 * @param {import('vue').MaybeRefOrGetter} orderId 路由里的订单 id
 * @param {() => object|null} displayed 页面当前**展示着**的订单（或进度快照）
 * @returns {{canAct: () => boolean, guard: (action?: string) => boolean}}
 */
export function useOrderGuard(orderId, displayed) {
  /** 展示中的订单 id；订单 / 进度都可能还没回来 */
  const shownId = () => {
    const shown = typeof displayed === 'function' ? displayed() : null
    return shown?.id ?? shown?.orderId ?? null
  }

  const urlId = () => {
    // 兼容 ref / computed / getter / 裸值
    const value = typeof orderId === 'function' ? orderId() : orderId
    const raw = value && typeof value === 'object' && 'value' in value ? value.value : value
    return raw == null ? '' : String(raw)
  }

  /**
   * 能否对当前展示的订单执行写操作。
   *
   * 展示中的订单还没有 id 时**放行**：没有可比对的基准就拦下来会把用户
   * 锁死在页面上（加载中、或接口没返回 id 的降级分支都可能走到这里）。
   * 这条「宁可放行也不要死锁」的取舍与原先四份实现一致。
   *
   * @returns {boolean}
   */
  function canAct() {
    const shown = shownId()
    if (shown == null) return true
    return String(shown) === urlId()
  }

  /**
   * 写操作前置检查。
   *
   * 这里不弹消息：提示语属于视图（有的用 ElMessage.warning，有的要对话框），
   * 所以返回值交给调用点自己决定怎么提示。提示文案本身统一在
   * {@link ORDER_SWITCHED_MESSAGE}，不再由四项各自硬编码。
   *
   * @returns {boolean} true = 可以继续
   */
  function guard() {
    return canAct()
  }

  return { canAct, guard }
}

/**
 * 提示语：四个视图原先各自硬编码了同一句文案。
 *
 * 放在这里是为了让「换一种说法」只改一处；同时也是那句文案的唯一可测点。
 */
export const ORDER_SWITCHED_MESSAGE = '页面已切换到其它订单，请刷新后重试'

/**
 * 陈旧响应的丢弃判定：请求出发时记下 target，回来时比对「现在还是不是它」。
 *
 * 供 `if (stale(target, currentId)) return` 这种内联写法统一使用 ——
 * 原先这个判断在四个文件里手写了 28 次，且 try / catch / finally 三处的
 * 比较方式不完全一致（有的比 `!=`，有的比 `!==`）。
 *
 * @param {string|number} [target] 请求出发时的订单 id
 * @param {string|number} [now] 当前订单 id
 * @returns {boolean} true = 响应已过期，应当丢弃
 */
export function isStaleResponse(target, now) {
  if (target == null || now == null) return false
  return String(target) !== String(now)
}
