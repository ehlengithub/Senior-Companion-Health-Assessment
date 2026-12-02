import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest'
import { createSosAlarm } from '@/utils/sosAudio'

describe('createSosAlarm 紧急求助铃声控制器', () => {
  let originalAudioContext

  beforeEach(() => {
    vi.useFakeTimers()
    originalAudioContext = window.AudioContext
  })

  afterEach(() => {
    vi.useRealTimers()
    window.AudioContext = originalAudioContext
  })

  it('在不支持 Web Audio API 时安全降级而不抛错', () => {
    window.AudioContext = undefined
    window.webkitAudioContext = undefined

    const alarm = createSosAlarm()
    const res = alarm.start()

    expect(res).toEqual({ playing: true, supported: false })
    expect(alarm.isPlaying()).toBe(true)

    alarm.stop()
    expect(alarm.isPlaying()).toBe(false)
    alarm.destroy()
  })

  it('AudioContext.resume 被拒绝时停止播放并触发 onAudioUnavailable 回调', async () => {
    const onUnavailable = vi.fn()

    class SuspendedAudioContext {
      constructor() {
        this.currentTime = 0
        this.state = 'suspended'
        this.destination = {}
      }

      resume() {
        return Promise.reject(new Error('Autoplay blocked'))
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

    window.AudioContext = SuspendedAudioContext

    const alarm = createSosAlarm({ onAudioUnavailable: onUnavailable })
    alarm.start()

    await Promise.resolve()
    await Promise.resolve()

    expect(onUnavailable).toHaveBeenCalledTimes(1)
    expect(alarm.isPlaying()).toBe(false)
    alarm.destroy()
  })

  it('在支持 AudioContext 时启动脉冲响铃并能正常停止与销毁', () => {
    const startSpy = vi.fn()
    const stopSpy = vi.fn()
    const closeSpy = vi.fn().mockResolvedValue(undefined)

    class MockAudioContext {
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
          start: startSpy,
          stop: stopSpy,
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
        return closeSpy()
      }
    }

    window.AudioContext = MockAudioContext

    const alarm = createSosAlarm()
    const res = alarm.start()

    expect(res).toEqual({ playing: true, supported: true })
    expect(startSpy).toHaveBeenCalledTimes(1)

    vi.advanceTimersByTime(900)
    expect(startSpy.mock.calls.length).toBeGreaterThanOrEqual(2)

    alarm.stop()
    expect(alarm.isPlaying()).toBe(false)
    expect(stopSpy).toHaveBeenCalled()

    const countAfterStop = startSpy.mock.calls.length
    vi.advanceTimersByTime(1000)
    expect(startSpy.mock.calls.length).toBe(countAfterStop)

    alarm.destroy()
    expect(closeSpy).toHaveBeenCalledTimes(1)
  })
})
