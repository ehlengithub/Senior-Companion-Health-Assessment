/**
 * 系统内 SOS 紧急求助铃声播放器（基于浏览器原生 Web Audio API）
 *
 * 特点：
 * - 零外部音频文件依赖，离线 / 内网演示同样稳定发声；
 * - 双音交替脉冲（880Hz ↔ 660Hz），辨识度高且通过柔和包络避免刺耳爆音；
 * - 组件卸载或手动解除时彻底清理振荡器与定时器，杜绝后台残留响铃；
 * - 在不支持 Web Audio API 或浏览器拦截发声时安全降级并通过回调通知 UI。
 */

const HIGH_FREQ_HZ = 880
const LOW_FREQ_HZ = 660
const PULSE_INTERVAL_MS = 450
const PEAK_GAIN = 0.22

export function createSosAlarm({ onAudioUnavailable } = {}) {
  let audioCtx = null
  let timerId = null
  let activeNodes = []
  let playing = false
  let toneToggle = false

  function getAudioContextClass() {
    if (typeof window === 'undefined') return null
    return window.AudioContext || window.webkitAudioContext || null
  }

  function playSinglePulse() {
    if (!audioCtx || !playing) return
    const now = audioCtx.currentTime
    const osc = audioCtx.createOscillator()
    const gain = audioCtx.createGain()

    osc.type = 'sine'
    osc.frequency.setValueAtTime(toneToggle ? LOW_FREQ_HZ : HIGH_FREQ_HZ, now)
    toneToggle = !toneToggle

    // 淡入淡出包络，避免启停咔哒声
    gain.gain.setValueAtTime(0.001, now)
    gain.gain.exponentialRampToValueAtTime(PEAK_GAIN, now + 0.04)
    gain.gain.exponentialRampToValueAtTime(0.001, now + 0.36)

    osc.connect(gain)
    gain.connect(audioCtx.destination)

    osc.start(now)
    osc.stop(now + 0.38)

    const pair = { osc, gain }
    activeNodes.push(pair)
    osc.onended = () => {
      activeNodes = activeNodes.filter((item) => item !== pair)
      try {
        osc.disconnect()
        gain.disconnect()
      } catch {
        // 节点已断开时静默忽略
      }
    }
  }

  function start() {
    if (playing) {
      return { playing: true, supported: Boolean(audioCtx) }
    }

    const AudioCtxClass = getAudioContextClass()
    if (!AudioCtxClass) {
      playing = true
      return { playing: true, supported: false }
    }

    try {
      if (!audioCtx || audioCtx.state === 'closed') {
        audioCtx = new AudioCtxClass()
      }
      if (audioCtx.state === 'suspended' && typeof audioCtx.resume === 'function') {
        audioCtx.resume().catch(() => {
          stop()
          onAudioUnavailable?.()
        })
      }
      playing = true
      toneToggle = false
      playSinglePulse()
      timerId = window.setInterval(playSinglePulse, PULSE_INTERVAL_MS)
      return { playing: true, supported: true }
    } catch {
      playing = false
      return { playing: false, supported: false }
    }
  }

  function stop() {
    playing = false
    if (timerId != null) {
      window.clearInterval(timerId)
      timerId = null
    }
    activeNodes.forEach(({ osc, gain }) => {
      try {
        osc.stop()
      } catch {
        // 已停止的振荡器忽略
      }
      try {
        osc.disconnect()
        gain.disconnect()
      } catch {
        // 已断开忽略
      }
    })
    activeNodes = []
  }

  function destroy() {
    stop()
    if (audioCtx && audioCtx.state !== 'closed' && typeof audioCtx.close === 'function') {
      audioCtx.close().catch(() => {})
    }
    audioCtx = null
  }

  return {
    start,
    stop,
    destroy,
    isPlaying: () => playing
  }
}
