import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import NlCompanionSosListener from '@/components/NlCompanionSosListener.vue'
import { useUserStore } from '@/store/modules/user'

const mockPush = vi.fn()
vi.mock('vue-router', () => ({
  useRouter: () => ({ push: mockPush })
}))

let capturedCallback = null
const mockStop = vi.fn()
vi.mock('@/api/message', () => ({
  subscribeSosAlert: vi.fn((cb) => {
    capturedCallback = cb
    return { stop: mockStop }
  }),
  markRead: vi.fn().mockResolvedValue({ affected: 1, unreadCount: 0 })
}))

import { subscribeSosAlert, markRead } from '@/api/message'

describe('NlCompanionSosListener 陪诊员端 SOS 实时监听组件', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    capturedCallback = null
    mockPush.mockReset()
    mockStop.mockReset()
    subscribeSosAlert.mockClear()
    markRead.mockClear()
  })

  afterEach(() => {
    vi.restoreAllMocks()
  })

  function mountListener() {
    return mount(NlCompanionSosListener, {
      global: {
        stubs: {
          'el-dialog': {
            props: ['modelValue'],
            template: '<div v-if="modelValue" class="el-dialog-stub"><slot /></div>'
          }
        }
      }
    })
  }

  it('非陪诊员角色不建立 SSE 订阅', () => {
    const store = useUserStore()
    store.token = 'tok'
    store.userInfo = { id: 101, role: 'FAMILY' }

    const wrapper = mountListener()
    expect(subscribeSosAlert).not.toHaveBeenCalled()
    wrapper.unmount()
  })

  it('陪诊员角色收到 ELDER_SOS 推送后弹窗提示，点击查看订单跳转并标记已读', async () => {
    const store = useUserStore()
    store.token = 'tok'
    store.userInfo = { id: 301, role: 'COMPANION' }

    const wrapper = mountListener()
    expect(subscribeSosAlert).toHaveBeenCalledTimes(1)
    expect(capturedCallback).toBeTypeOf('function')

    capturedCallback({
      messageId: 9001,
      messageType: 'ELDER_SOS',
      title: '老人紧急求助',
      content: '您正在服务的老人 张*海 发起了紧急求助（订单 NL202612020002），请立即联系或前往现场协助。',
      bizId: 1002,
      linkUrl: '/companion/execute/1002'
    })
    await wrapper.vm.$nextTick()

    expect(wrapper.find('.el-dialog-stub').exists()).toBe(true)
    expect(wrapper.text()).toContain('老人紧急求助')
    expect(wrapper.text()).toContain('张*海')
    expect(wrapper.text()).toContain('NL202612020002')

    await wrapper.find('.comp-sos__btn--primary').trigger('click')
    expect(markRead).toHaveBeenCalledWith(9001)
    expect(mockPush).toHaveBeenCalledWith('/companion/execute/1002')
    expect(wrapper.find('.el-dialog-stub').exists()).toBe(false)

    wrapper.unmount()
    expect(mockStop).toHaveBeenCalled()
  })
})
