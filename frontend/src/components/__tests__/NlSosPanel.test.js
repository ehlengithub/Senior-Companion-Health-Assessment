import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import NlSosPanel from '@/components/NlSosPanel.vue'

vi.mock('@/api/message', () => ({
  triggerElderSos: vi.fn()
}))

import { triggerElderSos } from '@/api/message'

describe('NlSosPanel 一键 SOS 紧急求助组件', () => {
  let originalAudioContext

  beforeEach(() => {
    vi.useFakeTimers()
    originalAudioContext = window.AudioContext
    triggerElderSos.mockReset()
    triggerElderSos.mockResolvedValue({
      notifiedCount: 1,
      orderNo: 'NL202612020001',
      triggeredAt: '2026-12-02 16:50:00'
    })
  })

  afterEach(() => {
    vi.useRealTimers()
    window.AudioContext = originalAudioContext
  })

  function mountPanel(props = {}) {
    return mount(NlSosPanel, {
      props: { elderName: '张奶奶', ...props },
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

  function installMockAudioContext() {
    window.AudioContext = class {
      constructor() {
        this.currentTime = 0
        this.state = 'running'
        this.destination = {}
      }

      createOscillator() {
        return {
          type: 'sine',
          frequency: { setValueAtTime: vi.fn() },
          connect: vi.fn(),
          disconnect: vi.fn(),
          start: vi.fn(),
          stop: vi.fn(),
          onended: null
        }
      }

      createGain() {
        return {
          gain: {
            setValueAtTime: vi.fn(),
            exponentialRampToValueAtTime: vi.fn()
          },
          connect: vi.fn(),
          disconnect: vi.fn()
        }
      }

      close() {
        this.state = 'closed'
        return Promise.resolve()
      }
    }
  }

  it('支持音频时点击 SOS 响铃、调用后端通知在途陪诊员并可暂停/恢复/解除', async () => {
    installMockAudioContext()
    const wrapper = mountPanel()

    expect(wrapper.find('.el-dialog-stub').exists()).toBe(false)

    await wrapper.find('.sos-card__trigger').trigger('click')
    await flushPromises()

    expect(triggerElderSos).toHaveBeenCalledTimes(1)
    expect(wrapper.find('.el-dialog-stub').exists()).toBe(true)
    expect(wrapper.text()).toContain('紧急求助铃声提醒中')
    expect(wrapper.text()).toContain('张奶奶')
    expect(wrapper.text()).toContain('已同步通知在途陪诊员（1 人 · 订单 NL202612020001）')

    const metaVals = wrapper.findAll('.sos-modal__meta-val')
    expect(metaVals[0].text()).toMatch(/^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}$/)
    expect(metaVals[0].text()).not.toContain('T')

    vi.advanceTimersByTime(3000)
    await wrapper.vm.$nextTick()
    expect(wrapper.text()).toContain('00:03')

    await wrapper.find('.sos-modal__btn--mute').trigger('click')
    expect(wrapper.text()).toContain('恢复铃声提醒')

    await wrapper.find('.sos-modal__btn--mute').trigger('click')
    expect(wrapper.text()).toContain('暂停铃声')

    await wrapper.find('.sos-modal__btn--safe').trigger('click')
    expect(wrapper.find('.el-dialog-stub').exists()).toBe(false)
    expect(wrapper.text()).toContain('确认安全并解除')

    wrapper.unmount()
  })

  it('无在途陪诊订单与接口失败时诚实提示仅本设备响铃', async () => {
    installMockAudioContext()
    triggerElderSos.mockResolvedValueOnce({ notifiedCount: 0, orderNo: null })

    const wrapper = mountPanel()
    await wrapper.find('.sos-card__trigger').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('当前暂无在途陪诊订单')

    await wrapper.find('.sos-modal__btn--safe').trigger('click')

    triggerElderSos.mockRejectedValueOnce(new Error('network'))
    await wrapper.find('.sos-card__trigger').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('陪诊员提醒发送失败')

    wrapper.unmount()
  })

  it('设备不支持 Web Audio 时隐藏静音按钮并展示视觉提醒文案', async () => {
    window.AudioContext = undefined
    window.webkitAudioContext = undefined

    const wrapper = mountPanel()
    await wrapper.find('.sos-card__trigger').trigger('click')
    await flushPromises()

    expect(wrapper.find('.sos-modal__btn--mute').exists()).toBe(false)
    expect(wrapper.text()).toContain('当前设备不支持自动发声，已开启全屏紧急提醒')
    expect(wrapper.find('.sos-modal__btn--safe').exists()).toBe(true)

    wrapper.unmount()
  })
})
