import { describe, it, expect } from 'vitest'
import {
  BUCKET,
  BUCKET_LABEL,
  bucketOf,
  countBuckets,
  bucketFlags,
  bucketText,
  countsAsMissed
} from '../medicationBucket'

/**
 * 服药四桶口径的前端闸门。
 *
 * 本模块存在的意义是「同一套判定只有一个实现」，所以用例的重点在两处：
 * 判定顺序与后端 `MedicationBucket.of` 一致、四桶恒构成划分（不重不漏）。
 */
describe('medicationBucket · 四桶判定', () => {
  it('status=MISSED → 漏服（即使 wasMissed 也为真）', () => {
    expect(bucketOf({ status: 'MISSED', wasMissed: true })).toBe(BUCKET.MISSED)
    expect(bucketOf({ status: 'MISSED', wasMissed: false })).toBe(BUCKET.MISSED)
  })

  it('wasMissed 且 status=TAKEN → 补记（不能算成普通已服）', () => {
    expect(bucketOf({ status: 'TAKEN', wasMissed: true })).toBe(BUCKET.LATE_TAKEN)
  })

  it('status=TAKEN 且没漏过 → 已服', () => {
    expect(bucketOf({ status: 'TAKEN', wasMissed: false })).toBe(BUCKET.TAKEN)
    expect(bucketOf({ status: 'TAKEN' })).toBe(BUCKET.TAKEN)
  })

  it('status=PENDING → 待服；此时 wasMissed 是脏数据，按当前状态归桶', () => {
    expect(bucketOf({ status: 'PENDING', wasMissed: true })).toBe(BUCKET.PENDING)
  })

  it('判定顺序：MISSED 优先于补记（先判 status 再判 wasMissed）', () => {
    // 顺序反了会把「判漏服后没补记」的任务算成补记
    expect(bucketOf({ status: 'MISSED', wasMissed: true })).toBe(BUCKET.MISSED)
  })

  it('后端下发了 bucket 就以后端为准（前端不二次推导）', () => {
    expect(bucketOf({ bucket: 'LATE_TAKEN', status: 'TAKEN', wasMissed: false })).toBe(BUCKET.LATE_TAKEN)
    expect(bucketOf({ bucket: 'MISSED', status: 'TAKEN' })).toBe(BUCKET.MISSED)
  })

  it('脏值 / 空值不抛异常：未知 status 归已服（与后端兜底一致）', () => {
    expect(bucketOf({ status: 'BOGUS' })).toBe(BUCKET.TAKEN)
    expect(bucketOf(null)).toBe(BUCKET.TAKEN)
    expect(bucketOf(undefined)).toBe(BUCKET.TAKEN)
  })
})

describe('medicationBucket · 计数与标记', () => {
  it('四桶恒构成划分：total === taken + lateTaken + missed + pending', () => {
    const tasks = [
      { status: 'TAKEN' },
      { status: 'TAKEN', wasMissed: true },
      { status: 'MISSED' },
      { status: 'PENDING' },
      { status: 'BOGUS' }
    ]
    const counts = countBuckets(tasks)
    expect(counts.total).toBe(5)
    expect(counts.taken).toBe(2) // TAKEN + 兜底的脏值
    expect(counts.lateTaken).toBe(1)
    expect(counts.missed).toBe(1)
    expect(counts.pending).toBe(1)
    expect(counts.taken + counts.lateTaken + counts.missed + counts.pending).toBe(counts.total)
  })

  it('空数组 / undefined → 全零，不抛异常', () => {
    expect(countBuckets([]).total).toBe(0)
    expect(countBuckets(undefined).total).toBe(0)
  })

  it('日历标记：同一天多种状态可以同时点亮', () => {
    const flags = bucketFlags([{ status: 'TAKEN' }, { status: 'MISSED' }])
    expect(flags.hasTaken).toBe(true)
    expect(flags.hasMissed).toBe(true)
    expect(flags.hasPending).toBe(false)
    expect(flags.hasLateTaken).toBe(false)
  })

  it('日历标记：补记单独一盏灯，不混进「已服」', () => {
    const flags = bucketFlags([{ status: 'TAKEN', wasMissed: true }])
    expect(flags.hasLateTaken).toBe(true)
    expect(flags.hasTaken).toBe(false)
  })
})

describe('medicationBucket · 文案与漏服口径', () => {
  it('补记显示「补记」而不是后端下发的「已服」', () => {
    expect(bucketText({ status: 'TAKEN', wasMissed: true, statusLabel: '已服' })).toBe('补记')
  })

  it('其余桶优先用后端 statusLabel（它带场景文案）', () => {
    expect(bucketText({ status: 'MISSED', statusLabel: '已判定漏服' })).toBe('已判定漏服')
    expect(bucketText({ status: 'PENDING' })).toBe(BUCKET_LABEL.PENDING)
  })

  it('countsAsMissed 含补记（与后端 PREDICATE_MISSED 同口径）', () => {
    expect(countsAsMissed({ status: 'MISSED' })).toBe(true)
    expect(countsAsMissed({ status: 'TAKEN', wasMissed: true })).toBe(true)
    expect(countsAsMissed({ status: 'TAKEN' })).toBe(false)
    expect(countsAsMissed({ status: 'PENDING' })).toBe(false)
  })
})
