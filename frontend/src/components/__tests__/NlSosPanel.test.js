import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { mount } from '@vue/test-utils'
import NlSosPanel from '@/components/NlSosPanel.vue'

describe('NlSosPanel 一键 SOS 紧急求助组件', () => {
  let originalAudioContext

  beforeEach(() => {
    vi.useFakeTimers()
    originalAudioContext = window.AudioContext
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

  it('支持音频时点击 SOS 响铃、显示本地时间与计时器，并可暂停/恢复/解除', async () => {
    installMockAudioContext()
    const wrapper = mountPanel()

    expect(wrapper.find('.el-dialog-stub').exists()).toBe(false)

    await wrapper.find('.sos-card__trigger').trigger('click')
    expect(wrapper.find('.el-dialog-stub').exists()).toBe(true)
    expect(wrapper.text()).toContain('紧急求助铃声提醒中')
    expect(wrapper.text()).toContain('张奶奶')

    // 触发时间不含 T/Z
    const metaVals = wrapper.findAll('.sos-modal__meta-val')
    expect(metaVals[0].text()).toMatch(/^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}$/)
    expect(metaVals[0].text()).not.toContain('T')

    vi.advanceTimersByTime(3000)
    await wrapper.vm.$nextTick()
    expect(wrapper.text()).toContain('00:03')

    // 暂停铃声
    await wrapper.find('.sos-modal__btn--mute').trigger('click')
    expect(wrapper.text()).toContain('恢复铃声提醒')

    // 恢复铃声
    await wrapper.find('.sos-modal__btn--mute').trigger('click')
    expect(wrapper.text()).toContain('暂停铃声')

    // 解除求助
    await wrapper.find('.sos-modal__btn--safe').trigger('click')
    expect(wrapper.find('.el-dialog-stub').exists()).toBe(false)
    expect(wrapper.text()).toContain('确认安全并解除')
    expect(wrapper.find('.sos-card__history .is-num').text()).toMatch(
      /^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}$/
    )

    wrapper.unmount()
  })

  it('设备不支持 Web Audio 时隐藏静音按钮并展示视觉提醒文案', async () => {
    window.AudioContext = undefined
    window.webkitAudioContext = undefined

    const wrapper = mountPanel()
    await wrapper.find('.sos-card__trigger').trigger('click')

    expect(wrapper.find('.sos-modal__btn--mute').exists()).toBe(false)
    expect(wrapper.text()).toContain('当前设备不支持自动发声，已开启全屏紧急提醒')
    expect(wrapper.find('.sos-modal__btn--safe').exists()).toBe(true)

    wrapper.unmount()
  })
})
