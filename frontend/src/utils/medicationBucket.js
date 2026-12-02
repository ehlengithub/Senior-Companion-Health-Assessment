/**
 * 服药任务的四桶口径（前端唯一真源）。
 *
 * 对应后端 `MedicationBucket` / `MedicationBucketSql`（ADR-0014）。
 *
 * ## 为什么前端要有一个「模块」而不是几处 if
 *
 * 「漏服 / 补记 / 待服 / 已服」这条判定原先写在两个页面里各一遍：
 * `family/medication.vue` 的日历与今日列表一份、`elder/medication.vue` 的日历一份，
 * 另加 `family/medication.vue` 的触达等级又把它重编码了第三次。
 * 三份都宣称「与后端 MedicationBucket 同顺序」，而顺序一改就要改三处、
 * 且没有任何测试会红 —— 因为它们是纯表达式，长在 `.vue` 里导不出来。
 *
 * 现在判定只在这里，两个页面 import 同一个函数。
 *
 * ## 后端优先
 *
 * 如果后端把桶名直接下发（`bucket` 字段），一律以后端为准：前端再推一遍
 * 只会在「补记」「跨零点」这类边界上与后端分叉，而分叉之后没有人能自查出来。
 * 本模块的推导只在后端未下发桶名时作为兜底。
 */

/** 四桶的字面量 —— 与后端 `MedicationBucketSql.CODE_*` 一一对应 */
export const BUCKET = {
  TAKEN: 'TAKEN',
  MISSED: 'MISSED',
  LATE_TAKEN: 'LATE_TAKEN',
  PENDING: 'PENDING'
}

/** 桶的中文名；与后端 `MedicationBucket.label` 一致 */
export const BUCKET_LABEL = {
  [BUCKET.TAKEN]: '已服',
  [BUCKET.MISSED]: '漏服',
  [BUCKET.LATE_TAKEN]: '补记',
  [BUCKET.PENDING]: '待服'
}

/**
 * 判定一条服药任务落在哪个桶。
 *
 * **判定顺序不能调换**（与后端 `MedicationBucket.of` 同序）：
 * 1. `status === 'MISSED'` → 漏服（一直没补记）；
 * 2. `wasMissed && status === 'TAKEN'` → 补记（只有 `wasMissed` 留着痕迹）；
 * 3. `status === 'PENDING'` → 待服（此时 `wasMissed` 是脏数据，按当前状态归桶）；
 * 4. 其余 → 已服。
 *
 * @param {{status?: string, wasMissed?: boolean, bucket?: string}} [task] 服药任务
 * @returns {string} 桶名，永远非空
 */
export function bucketOf(task) {
  if (!task) return BUCKET.TAKEN
  // 后端下发了桶名就以后端为准（见文件头「后端优先」）
  if (task.bucket && BUCKET_LABEL[task.bucket]) return task.bucket
  if (task.status === BUCKET.MISSED) return BUCKET.MISSED
  if (task.wasMissed && task.status === BUCKET.TAKEN) return BUCKET.LATE_TAKEN
  if (task.status === BUCKET.PENDING) return BUCKET.PENDING
  return BUCKET.TAKEN
}

/**
 * 一批任务 → 四桶计数。恒有 `total === taken + missed + lateTaken + pending`。
 *
 * @param {Array<object>} [tasks]
 * @returns {{total: number, taken: number, lateTaken: number, missed: number, pending: number}}
 */
export function countBuckets(tasks) {
  const counts = { total: 0, taken: 0, lateTaken: 0, missed: 0, pending: 0 }
  for (const task of tasks || []) {
    if (!task) continue
    counts.total++
    switch (bucketOf(task)) {
      case BUCKET.MISSED:
        counts.missed++
        break
      case BUCKET.LATE_TAKEN:
        counts.lateTaken++
        break
      case BUCKET.PENDING:
        counts.pending++
        break
      default:
        counts.taken++
    }
  }
  return counts
}

/**
 * 一批任务 → 日历格需要的「有没有」标记。
 *
 * @param {Array<object>} [tasks]
 * @returns {{hasTaken: boolean, hasLateTaken: boolean, hasPending: boolean, hasMissed: boolean}}
 */
export function bucketFlags(tasks) {
  const flags = { hasTaken: false, hasLateTaken: false, hasPending: false, hasMissed: false }
  for (const task of tasks || []) {
    if (!task) continue
    switch (bucketOf(task)) {
      case BUCKET.MISSED:
        flags.hasMissed = true
        break
      case BUCKET.LATE_TAKEN:
        flags.hasLateTaken = true
        break
      case BUCKET.PENDING:
        flags.hasPending = true
        break
      default:
        flags.hasTaken = true
    }
  }
  return flags
}

/**
 * 任务展示文案：补记不能显示成普通「已服」。
 *
 * @param {{status?: string, wasMissed?: boolean, bucket?: string, statusLabel?: string}} [task]
 * @returns {string} 后端下发过 statusLabel 时优先用它（它带场景文案）
 */
export function bucketText(task) {
  if (!task) return ''
  if (bucketOf(task) === BUCKET.LATE_TAKEN) return BUCKET_LABEL[BUCKET.LATE_TAKEN]
  return task.statusLabel || BUCKET_LABEL[bucketOf(task)] || ''
}

/**
 * 这条任务是否算「曾经漏过」（含补记）。
 *
 * 运营侧的漏服率口径就是这么算的（后端 `MedicationBucketSql.PREDICATE_MISSED`），
 * 前端在需要同一口径时调它，而不是各写一个 `status === 'MISSED' || wasMissed`。
 *
 * @param {object} [task]
 * @returns {boolean}
 */
export function countsAsMissed(task) {
  const bucket = bucketOf(task)
  return bucket === BUCKET.MISSED || bucket === BUCKET.LATE_TAKEN
}
