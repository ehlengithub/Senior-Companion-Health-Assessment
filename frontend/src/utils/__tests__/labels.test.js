import { describe, it, expect } from 'vitest'
import {
  TEXT_SCENE,
  orderStatusText,
  checkinNodeText,
  paymentStatusText,
  mealRelationText,
  genderText,
  mobilityText,
  relationText,
  isMasked,
  maskUnlessMasked,
  ORDER_STATUS_OPTIONS,
  CHECKIN_NODE_OPTIONS
} from '../labels'

/**
 * 界面文案模块的闸门。
 *
 * 重点在两件事：
 * 1. **后端 label 永远优先** —— 接口下发的是带场景的文案，本地表只是兜底；
 * 2. **打卡节点的场景差异是一份数据，不是几处 if** ——
 *    `ARRIVE` 在陪诊员页叫「到达医院」、在家属时间轴叫「已到达医院」、
 *    在代取药单上叫「到达药房」，三个答案来自同一处。
 */
describe('labels · 后端优先', () => {
  it('后端下发 statusLabel 时一律用它，忽略本地表', () => {
    expect(orderStatusText('PENDING', '等待接单中')).toBe('等待接单中')
    expect(checkinNodeText('ARRIVE', { backendLabel: '已经到了' })).toBe('已经到了')
  })

  it('后端没给时兜底成本地文案，不露裸枚举名', () => {
    expect(orderStatusText('IN_SERVICE')).toBe('服务中')
    expect(checkinNodeText('ARRIVE')).toBe('到院')
  })

  it('未知枚举名原样返回（不显示成「—」之类的空洞）', () => {
    expect(orderStatusText('WHATEVER')).toBe('WHATEVER')
  })

  it('空值返回空串，不抛异常', () => {
    expect(orderStatusText()).toBe('')
    expect(checkinNodeText()).toBe('')
    expect(paymentStatusText(null)).toBe('')
  })
})

describe('labels · 打卡节点的场景差异', () => {
  it('ARRIVE 在三个场景下有三个名字 —— 来自同一份数据', () => {
    expect(checkinNodeText('ARRIVE')).toBe('到院')
    expect(checkinNodeText('ARRIVE', { scene: TEXT_SCENE.COMPANION_ACTION })).toBe('到达医院')
    expect(checkinNodeText('ARRIVE', { scene: TEXT_SCENE.FAMILY_TIMELINE })).toBe('已到达医院')
  })

  it('场景没覆盖的节点回落到默认表（新增节点不必改场景表）', () => {
    expect(checkinNodeText('TAKE_MEDICINE', { scene: TEXT_SCENE.FAMILY_TIMELINE })).toBe('取药')
    expect(checkinNodeText('IN_CONSULT', { scene: TEXT_SCENE.COMPANION_ACTION })).toBe('就诊中')
  })

  it('代办类（ADR-0025）的地点措辞优先于场景：代取药不该说「到达医院」', () => {
    expect(checkinNodeText('ARRIVE', {
      scene: TEXT_SCENE.COMPANION_ACTION,
      serviceType: 'PICKUP_MEDICINE'
    })).toBe('到达药房')
    expect(checkinNodeText('ARRIVE', {
      scene: TEXT_SCENE.COMPANION_ACTION,
      serviceType: 'PICKUP_REPORT'
    })).toBe('到达检验楼')
  })

  it('陪诊类（ESCORT）不做地点覆盖，仍是医院的措辞', () => {
    expect(checkinNodeText('ARRIVE', {
      scene: TEXT_SCENE.COMPANION_ACTION,
      serviceType: 'ESCORT'
    })).toBe('到达医院')
  })

  it('代办类未覆盖的节点回落到场景 / 默认表', () => {
    expect(checkinNodeText('IN_CONSULT', { serviceType: 'PICKUP_MEDICINE' })).toBe('就诊中')
  })
})

describe('labels · 选项列表', () => {
  it('订单状态选项覆盖六个枚举，顺序稳定', () => {
    expect(ORDER_STATUS_OPTIONS.map((o) => o.key)).toEqual([
      'PENDING', 'ACCEPTED', 'IN_SERVICE', 'COMPLETED', 'REVIEWED', 'CANCELLED'
    ])
    expect(ORDER_STATUS_OPTIONS[0].label).toBe('待接单')
  })

  it('打卡节点选项与后端 CheckinNode 六节点同序', () => {
    expect(CHECKIN_NODE_OPTIONS.map((o) => o.key)).toEqual([
      'DEPART', 'ARRIVE', 'IN_CONSULT', 'TAKE_MEDICINE', 'LEAVE', 'FINISH'
    ])
  })
})

describe('labels · 其余枚举', () => {
  it('结算 / 用餐 / 性别 / 行动能力 / 关系都能取到文案', () => {
    expect(paymentStatusText('SETTLED')).toBe('已结算')
    expect(mealRelationText('AFTER_MEAL')).toBe('饭后')
    expect(genderText('FEMALE')).toBe('女')
    expect(mobilityText('WHEELCHAIR')).toBe('需轮椅')
    expect(relationText('DAUGHTER')).toBe('女儿')
  })

  it('空值不返回 undefined', () => {
    expect(paymentStatusText()).toBe('')
    expect(mealRelationText()).toBe('')
    expect(genderText()).toBe('')
    expect(mobilityText()).toBe('')
    expect(relationText()).toBe('')
  })
})

describe('labels · 脱敏判定（合规规则，不是视图细节）', () => {
  it('含 * 即视为已脱敏', () => {
    expect(isMasked('张*海')).toBe(true)
    expect(isMasked('139****2222')).toBe(true)
    expect(isMasked('张德海')).toBe(false)
  })

  it('非字符串 / 空值不误判', () => {
    expect(isMasked(null)).toBe(false)
    expect(isMasked(undefined)).toBe(false)
    expect(isMasked(123)).toBe(false)
  })

  it('maskUnlessMasked 不会在已脱敏值上重复脱敏', () => {
    const mask = (v) => v.replace(/./g, '*')
    expect(maskUnlessMasked('张*海', mask)).toBe('张*海')
    expect(maskUnlessMasked('张德海', mask)).toBe('***')
  })

  it('maskUnlessMasked 对空值原样返回（不把 null 变成空串）', () => {
    const mask = (v) => v.replace(/./g, '*')
    expect(maskUnlessMasked(null, mask)).toBe(null)
    expect(maskUnlessMasked('', mask)).toBe('')
  })
})
