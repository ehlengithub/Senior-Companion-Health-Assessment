<script setup>
/**
 * 用药管理家属版（M-12 + M-13 · docs/design/design.md §4 · PRD §2.2 §6.1 合规红线）
 *
 * 合规口径（docs/design/design.md §6.1 / 后端 docs/api/05-medication.md）：
 *   - 药品卡禁止出现营销/引导性表述（含可能被视为医疗建议的话）
 *   - 剂量输入框 label 固定为「家属录入剂量」
 *   - caption 写明「剂量由家属按医嘱录入，系统不提供建议」
 *   - 选药后展示后端下发的 disclaimer 免责声明（抽屉内 NlNoticeBar）
 *   - 页面底部固定免责声明条（NlComplianceBar）
 *
 * 数据来源（全部在 @/api/medication + @/api/user，已核对后端 DTO/VO）：
 *   - listElder({page,size})                 → 选老人（多老人可切换，默认第一个）
 *   - getTodayTasks(elderId)                  → 今日待服（返回 List<MedicationTaskVO>，直接是数组）
 *   - getMedicationCalendar({elderId,startDate,endDate}) → 服药日历（按天分组 + 区间汇总）
 *   - listMedicationPlans({page,size,elderId})→ 用药计划（分页，data.records）
 *   - createMedicationPlan(data) / updateMedicationPlan(id,data) / disableMedicationPlan(id)
 *   - confirmMedication(taskId, data)         → 家属代确认服药（无「标记漏服」接口，漏服由定时任务判定）
 *   - listMedicineDict({page,size,keyword})   → 选药 + disclaimer
 *
 * ⚠️ 字段真值（已读后端源码，未猜测）：
 *   - 服药任务的备注列是 `confirmRemark`（VO 字段名），不是 `remark`
 *   - 计划「结束日期」为空表示长期；frequency 为整数，timePoints 为 HH:mm 字符串数组
 *   - 日历响应为「区间元信息 + summary + days[]」，不是扁平数组；days 只含有任务的日期
 */
import { ref, computed, onMounted, onBeforeUnmount, watch, nextTick } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  NlPageShell, NlAppTabBar, NlCard, NlStatusChip, NlComplianceBar, NlNoticeBar, NlEmpty, NlSkeleton
} from '@/components'
import { useResponsive } from '@/composables/useResponsive'
import { useMonthCalendar } from '@/composables/useMonthCalendar'
import { readMedicationDraft, saveMedicationDraft, clearMedicationDraft } from '@/utils/medicationDraft'
import { listElder } from '@/api/user'
import { getNotificationPreference, updateNotificationPreference } from '@/api/message'
import {
  getTodayTasks, getMedicationCalendar, listMedicationPlans,
  createMedicationPlan, updateMedicationPlan, disableMedicationPlan,
  confirmMedication, listMedicineDict
} from '@/api/medication'
import { today, formatDate, formatTime, MEAL_RELATION_TEXT, labelOf } from '@/utils/format'
import { confirmThen } from '@/utils/confirm'

/* ====== 当前老人（多老人切换，默认第一个） ====== */
const elders = ref([])
const currentElderId = ref(null)
const elderLoading = ref(false)
/** R4：就诊人切换区加载失败（与「一个老人都没绑定」的空态区分开） */
const elderError = ref(false)

const pad = (n) => String(n).padStart(2, '0')
const dateKey = (y, m, d) => `${y}-${pad(m)}-${pad(d)}`

/* ====== 当前月份 / 月历 ====== */
const [ty, tm] = today().split('-')
const curYear = ref(Number(ty))
const curMonth = ref(Number(tm)) // 1-12

const monthName = computed(() => `${curYear.value} 年 ${curMonth.value} 月`)

function prev() {
  if (curMonth.value === 1) {
    curYear.value -= 1
    curMonth.value = 12
  } else {
    curMonth.value -= 1
  }
}
function next() {
  if (curMonth.value === 12) {
    curYear.value += 1
    curMonth.value = 1
  } else {
    curMonth.value += 1
  }
}

/* 日历数据：dateKey -> { hasTaken, hasPending, hasMissed } */
const calendarData = ref({})
const calendarSummary = ref(null)
const calendarLoading = ref(false)
const calendarError = ref(false)

const weeks = ['一', '二', '三', '四', '五', '六', '日']

// 月历骨架（offset 补位 + 7 列对齐）上提到 useMonthCalendar（收口迭代 E2）
const { cells: monthDays } = useMonthCalendar(curYear, curMonth)

const calendar = computed(() => {
  return monthDays.value.map((d) => {
    if (d == null) return null
    const isToday =
      d === Number(tm) && curMonth.value === Number(tm) && curYear.value === Number(ty)
    const key = dateKey(curYear.value, curMonth.value, d)
    const info = calendarData.value[key]
    const dots = info
      ? [
          info.hasTaken && 'taken',
          info.hasLateTaken && 'late-taken',
          info.hasPending && 'pending',
          info.hasMissed && 'missed'
        ].filter(Boolean)
      : []
    return { d, isToday, dots }
  })
})

/* ====== tab ====== */
const tab = ref('today') // calendar / today / plan

/* ====== 今日药品（真实接口） ====== */
const todayTasks = ref([])
const todayLoading = ref(false)
const todayError = ref(false)

/* ====== 计划（真实接口） ====== */
const plans = ref([])
const plansLoading = ref(false)
const plansError = ref(false)
const planTotal = ref(0)

/* ====== 提醒方式（V4 · P1-3）：站外短信 + 静默时段，仅家属可见 ====== */
const notifyPref = ref({ smsMissedEnabled: true, quietHoursEnabled: true })
const notifyLoading = ref(false)
const notifySaving = ref(false)

async function loadNotificationPreference() {
  notifyLoading.value = true
  try {
    const data = await getNotificationPreference()
    notifyPref.value = {
      smsMissedEnabled: data?.smsMissedEnabled !== false,
      quietHoursEnabled: data?.quietHoursEnabled !== false
    }
  } catch {
    // 读取失败保持默认展示；用户仍可操作，保存时拦截器会提示
  } finally {
    notifyLoading.value = false
  }
}

/** 开关变更即保存：el-switch 已先更新 v-model，失败时回滚到上一个值 */
async function saveNotifyPref(key) {
  const previous = !notifyPref.value[key]
  notifySaving.value = true
  try {
    const data = await updateNotificationPreference({
      smsMissedEnabled: notifyPref.value.smsMissedEnabled,
      quietHoursEnabled: notifyPref.value.quietHoursEnabled
    })
    notifyPref.value = {
      smsMissedEnabled: data?.smsMissedEnabled !== false,
      quietHoursEnabled: data?.quietHoursEnabled !== false
    }
    ElMessage.success('提醒设置已保存')
  } catch {
    notifyPref.value[key] = previous
  } finally {
    notifySaving.value = false
  }
}

/* ====== 订单转入的草稿（V4 · P1-2）：只含药名 / 次数 / 时间点，永不含剂量 ====== */
const pendingDraft = ref(readMedicationDraft())
/** 当前正在「填入」的草稿下标；保存成功后从草稿中移除 */
const activeDraftIndex = ref(-1)

function persistDraft() {
  if (!pendingDraft.value || !pendingDraft.value.items.length) {
    clearMedicationDraft()
    pendingDraft.value = null
    return
  }
  saveMedicationDraft(pendingDraft.value)
}

/* ====== 新建 / 编辑计划抽屉 ====== */
const planDialog = ref(false)
const planMode = ref('create') // create | edit
const editingPlanId = ref(null)
const planSaving = ref(false)
const medicineOptions = ref([])

/** < 768 让新建/编辑计划弹窗 fullscreen（T-08；用 isXs(≤767)替代 !isMd 修复大屏 PC bug） */
const { isXs } = useResponsive()
const medicineLoading = ref(false)
const medicineError = ref(false)
const selectedDisclaimer = ref('')

const MEAL_OPTIONS = [
  { value: 'BEFORE_MEAL', label: '饭前' },
  { value: 'AFTER_MEAL', label: '饭后' },
  { value: 'ANY', label: '不限' }
]

const planForm = ref({
  medicineId: null,
  dosage: '',
  timePoints: ['08:00'],
  startDate: '',
  endDate: '',
  mealRelation: 'AFTER_MEAL',
  remark: ''
})

/**
 * P2-1：用药计划表单改用 el-form + rules，错误落在字段下方。
 * 以前是「一次性 toast」式校验：一条条 if + ElMessage.warning，
 * 家属只能反复点保存、并靠记忆记住是哪一条不对；改成字段级报错后错在哪一眼可见。
 *
 * ⚠ 合规：剂量只校验**长度**，不判断是否合理 —— 系统不生成也不校验医嘱（见抽屉顶部提示）。
 * ⚠ 规则与文案与改造前逐条对齐，未增删：
 *    选药 / 单次用量非空 / 剂量 ≤50 字 / 每日 1–4 次 / 饭点关系 / 开始日期 /
 *    结束日期 ≥ 开始日期 / 备注 ≤200 字。
 */
const planFormRef = ref(null)
const planRules = {
  medicineId: [{ required: true, message: '请选择药品', trigger: 'change' }],
  dosage: [
    // 空串与纯空格都算「没录入」：与改造前 `!f.dosage.trim()` 的判断口径一致
    {
      validator: (_rule, value, cb) => {
        if (!value || !String(value).trim()) cb(new Error('请录入单次用量（按医嘱）'))
        else cb()
      },
      trigger: 'blur'
    },
    { max: 50, message: '单次用量不能超过 50 个字符', trigger: 'blur' }
  ],
  timePoints: [
    {
      validator: (_rule, value, cb) => {
        if (!Array.isArray(value) || value.length < 1 || value.length > 4) cb(new Error('每日次数须为 1–4 次'))
        else cb()
      },
      trigger: 'change'
    }
  ],
  mealRelation: [{ required: true, message: '请选择与饭点关系', trigger: 'change' }],
  startDate: [{ required: true, message: '请选择开始日期', trigger: 'change' }],
  endDate: [
    {
      validator: (_rule, value, cb) => {
        // 两个日期都是 YYYY-MM-DD，字典序比较即可
        if (value && value < planForm.value.startDate) cb(new Error('结束日期不能早于开始日期'))
        else cb()
      },
      trigger: 'change'
    }
  ],
  remark: [{ max: 200, message: '备注不能超过 200 个字符', trigger: 'blur' }]
}

/* ====== 加载逻辑 ====== */
async function loadElders() {
  elderLoading.value = true
  try {
    const data = await listElder({ page: 1, size: 100 })
    elders.value = data?.records || []
    if (currentElderId.value == null && elders.value.length) {
      currentElderId.value = elders.value[0].id
    }
    elderError.value = false
  } catch {
    elders.value = []
    elderError.value = true
  } finally {
    elderLoading.value = false
  }
}

async function loadToday() {
  if (currentElderId.value == null) return
  todayLoading.value = true
  try {
    const data = await getTodayTasks(currentElderId.value)
    todayTasks.value = Array.isArray(data) ? data : []
    todayError.value = false
  } catch {
    todayTasks.value = []
    todayError.value = true
  } finally {
    todayLoading.value = false
  }
}

async function loadCalendar() {
  if (currentElderId.value == null) return
  calendarLoading.value = true
  try {
    const startDate = dateKey(curYear.value, curMonth.value, 1)
    const lastDay = new Date(curYear.value, curMonth.value, 0).getDate()
    const endDate = dateKey(curYear.value, curMonth.value, lastDay)
    const data = await getMedicationCalendar({ elderId: currentElderId.value, startDate, endDate })
    const map = {}
    ;(data?.days || []).forEach((day) => {
      const key = day.date != null ? String(day.date) : ''
      const tasks = day.tasks || []
      // 收口 B · P0-8：四态桶，补记不再显示为普通「已服」
      const info = { hasTaken: false, hasLateTaken: false, hasPending: false, hasMissed: false }
      tasks.forEach((t) => {
        if (t.status === 'MISSED') info.hasMissed = true
        else if (t.wasMissed && t.status === 'TAKEN') info.hasLateTaken = true
        else if (t.status === 'PENDING') info.hasPending = true
        else info.hasTaken = true
      })
      if (key) map[key] = info
    })
    calendarData.value = map
    calendarSummary.value = data?.summary || null
    calendarError.value = false
  } catch {
    calendarData.value = {}
    calendarSummary.value = null
    calendarError.value = true
  } finally {
    calendarLoading.value = false
  }
}

async function loadPlans() {
  if (currentElderId.value == null) return
  plansLoading.value = true
  try {
    const data = await listMedicationPlans({ page: 1, size: 100, elderId: currentElderId.value })
    plans.value = data?.records || []
    planTotal.value = data?.total || 0
    plansError.value = false
  } catch {
    plans.value = []
    planTotal.value = 0
    plansError.value = true
  } finally {
    plansLoading.value = false
  }
}

function reloadAll() {
  loadToday()
  loadCalendar()
  loadPlans()
}

watch(currentElderId, (id) => {
  if (id != null) reloadAll()
})
watch([curYear, curMonth], () => {
  if (currentElderId.value != null) loadCalendar()
})

/* ====== 今日：确认服药（家属代确认） ====== */
const confirmingId = ref(null)

async function confirmTaken(m) {
  // confirmThen 把「用户是否点了确认」变成布尔：取消时静默返回 false，不发请求
  const ok = await confirmThen(() =>
    ElMessageBox.confirm(
      `确认「${m.medicineName}」已服用？记录后将推送给所有绑定家属。`,
      '确认服药',
      { confirmButtonText: '确认已服', type: 'warning' }
    )
  )
  if (!ok) return
  confirmingId.value = m.id
  try {
    await confirmMedication(m.id, {})
    ElMessage.success('已记录')
    await loadToday()
  } catch {
    // 拦截器已弹错误提示，这里不再重复弹
  } finally {
    confirmingId.value = null
  }
}

/* ==========================================================================
 * 漏服三级触达（《设计定位》v1.0 §5.3）
 * --------------------------------------------------------------------------
 * 规范：一级蓝色浅底（提醒老人）／二级琥珀浅底（再次提醒并通知家属）／
 *       三级红色浅底 + 图标（升级通知并留痕），且「文案 / 颜色 / 图标必须成套」。
 *
 * 阈值**与后端 ReminderLevelPolicy 同源**，不自造一套：
 *   LEVEL_1_AFTER = 30min（通知家属）   LEVEL_2_AFTER = 2h（通知陪诊员）
 *   LEVEL_3_AFTER = 24h（通知管理员）
 * 按规范的语义映射为：<30min → 一级（只提醒老人）；
 * ≥30min → 二级（家属被通知）；≥2h 或已判漏服 → 三级（已升级并留痕）。
 *
 * ⚠️ 后端 medication_task 表里有权威的 notify_level 列（V11），但
 *    MedicationTaskVO 目前没有透出这个字段。所以这里按同一套阈值**推导**，
 *    属于过渡实现：VO 一旦暴露 notifyLevel，应改为直接读后端值、这里的
 *    时间判断降级为兜底。已记入待办。
 * ========================================================================== */
const LEVEL2_AFTER_MINUTES = 30 // = ReminderLevelPolicy.LEVEL_1_AFTER
const LEVEL3_AFTER_MINUTES = 120 // = ReminderLevelPolicy.LEVEL_2_AFTER
const SNOOZE_MINUTES = 10

/** 每分钟推一次，让「逾期多久」与「稍后是否到期」随时间自动收敛，不必刷新页面 */
const nowTick = ref(Date.now())
let tickTimer = null

/**
 * 三级触达的成套文案。
 *
 * ⚠️ 三级有**两种成因**，文案必须分开，否则会和状态 Chip 打架：
 *   ① 后端已判定漏服（status=MISSED）→ 说「已判定漏服」；
 *   ② 只是长时间未确认、还没被判漏服 → 说「长时间未确认」。
 * 早先统一写成「已升级为漏服」，会出现「待服」Chip 配「已判漏服」横幅的矛盾。
 */
const REMIND_LEVELS = {
  1: { title: '该服药了', desc: '到时间了，记得提醒老人服药' },
  2: { title: '还未确认服药', desc: '已超过计划时间 30 分钟，家属已收到提醒' },
}

function remindText(m) {
  if (remindLevel(m) !== 3) return REMIND_LEVELS[remindLevel(m)] || REMIND_LEVELS[1]
  const judgedMissed = m.status === 'MISSED' || m.wasMissed
  return judgedMissed
    ? { title: '已判定漏服', desc: '系统已升级通知并留痕，请尽快联系老人核实' }
    : { title: '长时间未确认', desc: '已超 2 小时未确认，已升级通知家属与陪诊员' }
}

/** 计算触达等级：0 = 无需提示（已服） */
function remindLevel(m) {
  if (!m) return 0
  if (m.status === 'TAKEN') return 0
  // 后端已判定漏服的，直接三级（这是权威事实，不靠时间推算）
  if (m.status === 'MISSED' || m.wasMissed) return 3
  const planned = m.planTime ? new Date(String(m.planTime).replace(' ', 'T')).getTime() : NaN
  if (Number.isNaN(planned)) return 1
  const overdueMin = (nowTick.value - planned) / 60000
  if (overdueMin >= LEVEL3_AFTER_MINUTES) return 3
  if (overdueMin >= LEVEL2_AFTER_MINUTES) return 2
  return 1
}

/* 「稍后」：本地推迟 10 分钟。期间收起两个按钮、只留一句说明，避免反复打扰。
   纯前端状态 —— 后端没有 snooze 接口，刷新页面即失效，这一点在按钮提示里讲明。 */
const snoozedUntil = ref({})
const snoozeTick = ref(0)

function snooze(m) {
  snoozedUntil.value = { ...snoozedUntil.value, [m.id]: Date.now() + SNOOZE_MINUTES * 60000 }
  snoozeTick.value = Date.now()
  ElMessage.info(`已推迟 ${SNOOZE_MINUTES} 分钟提醒`)
}

function isSnoozed(m) {
  void snoozeTick.value // 建立响应式依赖：时间到点后模板能重算
  const until = snoozedUntil.value[m.id]
  return !!until && until > Date.now()
}

onMounted(() => {
  tickTimer = setInterval(() => {
    nowTick.value = Date.now()
    snoozeTick.value = Date.now()
  }, 60000)
})

onBeforeUnmount(() => {
  if (tickTimer) clearInterval(tickTimer)
  tickTimer = null
})

/* ====== 计划：停用（保留历史服药记录） ====== */
async function disablePlan(p) {
  // confirmThen 把「用户是否点了确认」变成布尔：取消时静默返回 false，不发请求
  const ok = await confirmThen(() =>
    ElMessageBox.confirm(
      `确认停用「${p.medicineName}」用药计划？停用后不再生成新的服药任务，但历史服药记录会完整保留。`,
      '停用计划',
      { confirmButtonText: '确认停用', type: 'warning' }
    )
  )
  if (!ok) return
  try {
    await disableMedicationPlan(p.id)
    ElMessage.success('已停用，历史服药记录保留')
    await loadPlans()
  } catch {
    // 拦截器已弹错误提示
  }
}

/* ====== 计划：新建 / 编辑 ====== */
/**
 * 抽屉复用同一个 el-form：重新打开时清掉上一轮残留的字段报错（P2-1），
 * 否则上一次没填完的红色提示会挂在新建/编辑的表单上。
 */
async function resetPlanValidation() {
  await nextTick()
  planFormRef.value?.clearValidate()
}

/**
 * 打开新建抽屉。
 *
 * @param {object|null} draftItem 来自订单草稿的一项：只预填药名匹配结果 / 次数 / 时间点，
 *   **剂量保持空白且必填** —— 系统不生成、不推断任何用量。
 */
async function openCreatePlan(draftItem = null, draftIndex = -1) {
  planMode.value = 'create'
  editingPlanId.value = null
  activeDraftIndex.value = draftItem ? draftIndex : -1
  planForm.value = {
    medicineId: draftItem?.medicineId ?? null,
    dosage: '',
    timePoints: draftItem?.timePoint ? [draftItem.timePoint] : ['08:00'],
    startDate: '',
    endDate: '',
    mealRelation: 'AFTER_MEAL',
    remark: ''
  }
  selectedDisclaimer.value = ''
  planDialog.value = true
  await resetPlanValidation()
  await loadMedicineOptions(draftItem?.medicineId ?? null)
  if (draftItem && draftItem.matched === false) {
    ElMessage.info('未匹配到药品字典，请手动选择药品')
  }
  if (draftItem && draftItem.frequency > 1) {
    ElMessage.info(`该草稿记录每日 ${draftItem.frequency} 次，请补充其余时间点`)
  }
}

/**
 * 进入页面时应用「订单转入草稿」：切到计划 tab、切到订单老人、
 * 预填第一项并打开抽屉，其余项在计划 tab 顶部逐项「填入」。
 */
async function applyDraftFromOrder() {
  const draft = pendingDraft.value
  if (!draft || !draft.items.length) return
  const target = elders.value.find((e) => String(e.id) === String(draft.elderId))
  if (!target) {
    ElMessage.warning('订单就诊老人不在当前绑定列表，草稿暂未应用')
    return
  }
  currentElderId.value = target.id
  tab.value = 'plan'
  await openCreatePlan(draft.items[0], 0)
}

function discardDraft() {
  clearMedicationDraft()
  pendingDraft.value = null
  activeDraftIndex.value = -1
}

function openEditPlan(p) {
  planMode.value = 'edit'
  editingPlanId.value = p.id
  activeDraftIndex.value = -1
  planForm.value = {
    medicineId: p.medicineId ?? null,
    dosage: p.dosage || '',
    timePoints: Array.isArray(p.timePoints) && p.timePoints.length ? [...p.timePoints] : ['08:00'],
    startDate: p.startDate != null ? String(p.startDate) : '',
    endDate: p.endDate != null ? String(p.endDate) : '',
    mealRelation: p.mealRelation || 'AFTER_MEAL',
    remark: p.remark || ''
  }
  selectedDisclaimer.value = ''
  planDialog.value = true
  resetPlanValidation()
  loadMedicineOptions(p.medicineId)
}

async function loadMedicineOptions(preselectId) {
  medicineLoading.value = true
  try {
    const data = await listMedicineDict({ page: 1, size: 100 })
    medicineOptions.value = data?.records || []
    if (preselectId != null) {
      const opt = medicineOptions.value.find((x) => x.id === preselectId)
      if (opt) selectedDisclaimer.value = opt.disclaimer || ''
    }
    medicineError.value = false
  } catch {
    medicineOptions.value = []
    medicineError.value = true
  } finally {
    medicineLoading.value = false
  }
}

function onMedicineChange(id) {
  const opt = medicineOptions.value.find((x) => x.id === id)
  selectedDisclaimer.value = opt ? (opt.disclaimer || '') : ''
}

function addTimePoint() {
  if (planForm.value.timePoints.length < 4) planForm.value.timePoints.push('12:00')
}
function removeTimePoint(i) {
  if (planForm.value.timePoints.length > 1) planForm.value.timePoints.splice(i, 1)
}

function buildPlanPayload() {
  const f = planForm.value
  const payload = {
    medicineId: f.medicineId,
    dosage: f.dosage.trim(),
    frequency: f.timePoints.length,
    timePoints: [...f.timePoints],
    startDate: f.startDate,
    endDate: f.endDate || '',
    mealRelation: f.mealRelation,
    remark: f.remark ? f.remark.trim() : undefined
  }
  if (planMode.value === 'create') payload.elderId = currentElderId.value
  return payload
}

/**
 * P2-1：校验交给 el-form —— 错误落在字段下方。
 * 原来的 validatePlan()（一次性 toast）已删除：它一次只报一条错，
 * 家属得反复点保存才能试出全部问题。
 */
async function submitPlan() {
  if (!planFormRef.value) return
  try {
    await planFormRef.value.validate()
  } catch {
    return // 有字段没过：报错已显示在对应输入框下方
  }
  planSaving.value = true
  try {
    const payload = buildPlanPayload()
    if (planMode.value === 'create') {
      await createMedicationPlan(payload)
      ElMessage.success('计划已添加')
      if (activeDraftIndex.value >= 0 && pendingDraft.value) {
        pendingDraft.value.items.splice(activeDraftIndex.value, 1)
        persistDraft()
      }
      activeDraftIndex.value = -1
    } else {
      await updateMedicationPlan(editingPlanId.value, payload)
      ElMessage.success('已保存')
    }
    planDialog.value = false
    await loadPlans()
  } catch {
    // 拦截器已弹错误提示
  } finally {
    planSaving.value = false
  }
}

onMounted(async () => {
  await loadElders()
  await loadNotificationPreference()
  await applyDraftFromOrder()
})
</script>

<template>
  <NlPageShell title="用药管理" :has-tabs="true" :back="false">
    <!-- 老人切换（多老人）：加载失败时给可重试的错误态，而不是静默藏起来 -->
    <section v-if="elders.length" class="elder-tabs">
      <button
        v-for="e in elders"
        :key="e.id"
        :class="['elder-tabs__btn', { 'is-active': e.id === currentElderId }]"
        @click="currentElderId = e.id"
      >
        {{ e.name || e.elderName || ('老人' + e.id) }}
      </button>
    </section>

    <NlEmpty
      v-else-if="elderError"
      type="network"
      title="就诊人加载失败"
      action-text="重试"
      @action="loadElders"
    />

    <!-- 顶部 Tab -->
    <section class="med-tabs">
      <button
        v-for="t in [
          { key: 'calendar', label: '日历' },
          { key: 'today', label: '今日' },
          { key: 'plan', label: '计划' }
        ]"
        :key="t.key"
        :class="['med-tabs__btn', { 'is-active': tab === t.key }]"
        @click="tab = t.key"
      >
        {{ t.label }}
      </button>
    </section>

    <!-- ==================== 日历视图 ==================== -->
    <NlCard v-if="tab === 'calendar'" class="calendar-card">
      <div class="cal-head">
        <button class="cal-head__nav" aria-label="上个月" @click="prev">
          <svg viewBox="0 0 16 16" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M10 4L6 8l4 4" />
          </svg>
        </button>
        <span class="nl-h2 is-num cal-head__title">{{ monthName }}</span>
        <button class="cal-head__nav" aria-label="下个月" @click="next">
          <svg viewBox="0 0 16 16" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round">
            <path d="M6 4l4 4-4 4" />
          </svg>
        </button>
      </div>

      <div class="cal-weeks">
        <div v-for="w in weeks" :key="w" class="cal-weeks__cell">{{ w }}</div>
      </div>
      <NlSkeleton v-if="calendarLoading" :count="6" />
      <NlEmpty
        v-else-if="calendarError"
        type="network"
        title="服药日历加载失败"
        action-text="重试"
        @action="loadCalendar"
      />
      <div v-else class="cal-grid">
        <div
          v-for="(cell, i) in calendar"
          :key="i"
          :class="['cal-cell', { 'is-today': cell?.isToday, 'is-empty': !cell }]"
        >
          <template v-if="cell">
            <span class="cal-cell__day is-num">{{ cell.d }}</span>
            <ul v-if="cell.dots.length" class="cal-cell__dots">
              <li v-for="n in cell.dots" :key="n" :class="['dot', 'is-' + n]" />
            </ul>
          </template>
        </div>
      </div>

      <div v-if="!calendarLoading && calendarSummary" class="cal-summary nl-caption nl-text-muted">
        本区间 按时已服 {{ calendarSummary.takenCount != null ? calendarSummary.takenCount : 0 }}
        · 补记 {{ calendarSummary.lateTakenCount != null ? calendarSummary.lateTakenCount : 0 }}
        · 待服 {{ calendarSummary.pendingCount != null ? calendarSummary.pendingCount : 0 }}
        · 漏服 {{ calendarSummary.missedCount != null ? calendarSummary.missedCount : 0 }}
        <template v-if="calendarSummary.missedRate">（漏服含补记，{{ calendarSummary.missedRate }}）</template>
      </div>

      <div class="cal-legend">
        <span><i class="dot is-taken" />按时已服</span>
        <span><i class="dot is-late-taken" />补记</span>
        <span><i class="dot is-pending" />待服</span>
        <span><i class="dot is-missed" />漏服</span>
      </div>
    </NlCard>

    <!-- ==================== 今日服药 ==================== -->
    <NlCard v-if="tab === 'today'">
      <template #title>
        <span class="nl-h2">今日服药</span>
      </template>
      <NlNoticeBar tone="warning" icon>
        剂量由家属按医嘱录入，系统不提供任何用药建议；服药确认将推送给所有绑定家属。
      </NlNoticeBar>

      <NlSkeleton v-if="todayLoading" :count="3" />
      <NlEmpty
        v-else-if="todayError"
        type="network"
        title="今日服药加载失败"
        action-text="重试"
        @action="loadToday"
      />
      <NlEmpty
        v-else-if="!todayTasks.length"
        title="今天没有服药任务"
        description="去「计划」tab 新建用药计划"
      />
      <ul v-else class="med-list">
        <li v-for="m in todayTasks" :key="m.id" class="med-item">
          <div class="med-item__head">
            <div>
              <div class="nl-h3">{{ m.medicineName }}</div>
              <div class="nl-caption nl-text-muted">
                {{ m.dosage }} · {{ m.mealRelationLabel || labelOf(MEAL_RELATION_TEXT, m.mealRelation) }}<template v-if="m.planTime"> · {{ formatTime(m.planTime) }}</template>
              </div>
            </div>
            <!-- 保留 main 的「补记」文案（漏服后补记 ≠ 普通已服），
                 但去掉 :dot —— 本分支的 Chip 已改为前置状态图标，dot 会顶掉图标 -->
            <NlStatusChip
              scope="task"
              :status="m.status"
              :text="m.wasMissed && m.status === 'TAKEN' ? '补记' : m.statusLabel"
            />
          </div>

          <!-- 漏服三级触达（§5.3）：颜色 + 图标 + 文案成套，三者都随等级切换 -->
          <p
            v-if="remindLevel(m)"
            :class="['med-banner', `is-lv${remindLevel(m)}`]"
            role="status"
          >
            <svg class="med-banner__icon" viewBox="0 0 16 16" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
              <template v-if="remindLevel(m) === 3">
                <path d="M8 2.2l5.6 9.8H2.4L8 2.2z" />
                <path d="M8 6.4v2.4" />
                <circle cx="8" cy="10.6" r="0.7" fill="currentColor" stroke="none" />
              </template>
              <template v-else-if="remindLevel(m) === 2">
                <circle cx="8" cy="8" r="6.2" />
                <path d="M8 4.6v3.9" />
                <circle cx="8" cy="11.2" r="0.7" fill="currentColor" stroke="none" />
              </template>
              <template v-else>
                <path d="M4.2 6.5a3.8 3.8 0 117.6 0c0 2.4.9 3.4.9 3.4H3.3s.9-1 .9-3.4z" />
                <path d="M6.6 12.4a1.5 1.5 0 002.8 0" />
              </template>
            </svg>
            <span class="med-banner__text">
              <strong>{{ remindText(m).title }}</strong>
              {{ remindText(m).desc }}
            </span>
          </p>
          <p v-if="m.confirmRemark" class="nl-caption nl-text-muted med-item__desc">备注：{{ m.confirmRemark }}</p>
          <div class="med-item__row">
            <span v-if="m.status === 'TAKEN'" class="nl-caption nl-text-muted">
              {{ formatTime(m.confirmTime) }}<template v-if="m.confirmByName"> · {{ m.confirmByName }}</template>
            </span>
            <span v-else-if="isSnoozed(m)" class="nl-caption nl-text-muted">
              已稍后，{{ SNOOZE_MINUTES }} 分钟内不再提醒
            </span>
            <span v-else></span>
            <div class="med-item__act">
              <template v-if="m.status !== 'TAKEN' && !isSnoozed(m)">
                <el-button round size="small" @click="snooze(m)">稍后</el-button>
                <el-button
                  type="primary"
                  round
                  size="small"
                  :loading="confirmingId === m.id"
                  @click="confirmTaken(m)"
                >
                  已服药
                </el-button>
              </template>
            </div>
          </div>
        </li>
      </ul>
    </NlCard>

    <!-- ==================== 计划列表 ==================== -->
    <NlCard v-if="tab === 'plan'" plain>
      <template #title>
        <span class="nl-h2">用药计划</span>
      </template>
      <p class="nl-caption nl-text-muted plan-tip">
        剂量字段为家属录入，仅作提醒用途，不构成任何用药建议。<br>
        提醒方式：漏服后系统将通过站内信通知所有绑定家属；若老人当天有进行中的陪诊订单，会同步提醒该单陪诊员。
      </p>

      <!-- V4 · P1-3：站外短信开关 + 静默时段说明。关闭后站内信仍保留 -->
      <section class="notify-pref" aria-label="提醒方式">
        <div class="notify-pref__head nl-h3">提醒方式</div>
        <p class="notify-pref__desc nl-caption nl-text-muted">
          站外短信仅提醒漏服这件事，内容只含药名与计划时间，不含任何用药建议；关闭后漏服提醒仍会以站内信发送。
        </p>
        <div class="notify-pref__row">
          <div class="notify-pref__label">
            <span>漏服站外短信</span>
            <span class="nl-caption nl-text-muted">发送到家属手机</span>
          </div>
          <el-switch
            v-model="notifyPref.smsMissedEnabled"
            :disabled="notifyLoading || notifySaving"
            @change="saveNotifyPref('smsMissedEnabled')"
          />
        </div>
        <div class="notify-pref__row">
          <div class="notify-pref__label">
            <span>静默时段</span>
            <span class="nl-caption nl-text-muted">22:00–08:00 不发送，短信顺延至次日 08:00</span>
          </div>
          <el-switch
            v-model="notifyPref.quietHoursEnabled"
            :disabled="notifyLoading || notifySaving"
            @change="saveNotifyPref('quietHoursEnabled')"
          />
        </div>
      </section>

      <!-- V4 · P1-2：从订单转入的草稿。只带药名 / 次数 / 时间点，剂量必须家属自行录入 -->
      <NlNoticeBar v-if="pendingDraft" tone="info" icon>
        已从订单 ID {{ pendingDraft.orderId }} 转入 {{ pendingDraft.items.length }} 项草稿。
        用量请按医嘱在下方表单自行填写，系统不生成也不提供剂量建议。
      </NlNoticeBar>
      <ul v-if="pendingDraft" class="draft-list">
        <li v-for="(it, i) in pendingDraft.items" :key="i" class="draft-item">
          <div class="draft-item__body">
            <div class="nl-h3">
              {{ it.medicineName }}
              <span v-if="it.matched === false" class="draft-item__unmatched">（未匹配到药品字典）</span>
            </div>
            <div class="nl-caption nl-text-muted">每日 {{ it.frequency }} 次 · {{ it.timePoint }}</div>
          </div>
          <el-button text type="primary" size="small" @click="openCreatePlan(it, i)">填入</el-button>
        </li>
      </ul>
      <el-button
        v-if="pendingDraft"
        text
        size="small"
        class="draft-discard"
        @click="discardDraft"
      >
        放弃剩余草稿
      </el-button>

      <NlSkeleton v-if="plansLoading" :count="3" />
      <NlEmpty
        v-else-if="plansError"
        type="network"
        title="用药计划加载失败"
        action-text="重试"
        @action="loadPlans"
      />
      <NlEmpty
        v-else-if="!plans.length"
        title="还没有用药计划"
        description="点击下方按钮为老人添加用药计划"
      />
      <ul v-else class="plan-list">
        <li v-for="p in plans" :key="p.id" class="plan-item">
          <div class="plan-item__head">
            <span class="nl-h3">{{ p.medicineName }}</span>
            <NlStatusChip scope="plan" :status="p.status" :text="p.statusLabel" />
          </div>
          <dl class="plan-item__dl">
            <dt>剂量</dt><dd>{{ p.dosage }}<small v-if="p.remark">（{{ p.remark }}）</small></dd>
            <dt>频次</dt>
            <dd>每日 {{ p.frequency }} 次<template v-if="p.timePoints && p.timePoints.length"> · {{ p.timePoints.join('、') }}</template></dd>
            <dt>饭点</dt><dd>{{ p.mealRelationLabel || labelOf(MEAL_RELATION_TEXT, p.mealRelation) }}</dd>
            <dt>起止</dt><dd class="is-num">{{ formatDate(p.startDate) }} ~ {{ p.endDate != null ? formatDate(p.endDate) : '长期' }}</dd>
          </dl>
          <div class="plan-item__ops">
            <el-button text size="small" @click="openEditPlan(p)">编辑</el-button>
            <el-button
              v-if="p.status === 'ACTIVE'"
              text
              type="danger"
              size="small"
              @click="disablePlan(p)"
            >
              停用
            </el-button>
          </div>
        </li>
      </ul>
      <el-button type="primary" plain round size="large" class="plan-add" @click="openCreatePlan()">
        + 新建用药计划
      </el-button>
    </NlCard>

    <!-- 新建 / 编辑计划抽屉 -->
    <el-dialog
      v-model="planDialog"
      :title="planMode === 'create' ? '新建用药计划' : '编辑用药计划'"
      width="92%"
      :fullscreen="isXs"
      top="5vh"
      append-to-body
    >
      <NlNoticeBar tone="warning" icon>
        剂量由家属按医嘱录入，系统不生成也不校验剂量是否合理。
      </NlNoticeBar>
      <el-form ref="planFormRef" :model="planForm" :rules="planRules" label-position="top" class="plan-form">
        <el-form-item v-if="medicineError" label="药品" prop="medicineId">
          <!-- 药品字典拉取失败：下拉会静默变空，这里显式给错误态 + 就地重试 -->
          <NlEmpty
            type="network"
            title="药品字典加载失败"
            action-text="重试"
            @action="loadMedicineOptions"
          />
        </el-form-item>
        <el-form-item v-else label="药品" prop="medicineId">
          <el-select
            v-model="planForm.medicineId"
            placeholder="选择药品（通用信息）"
            :loading="medicineLoading"
            filterable
            style="width: 100%"
            @change="onMedicineChange"
          >
            <el-option
              v-for="opt in medicineOptions"
              :key="opt.id"
              :label="opt.tradeName ? opt.name + '（' + opt.tradeName + '）' : opt.name"
              :value="opt.id"
            />
          </el-select>
        </el-form-item>
        <NlNoticeBar v-if="selectedDisclaimer" tone="info" icon>
          {{ selectedDisclaimer }}
        </NlNoticeBar>
        <el-form-item label="家属录入剂量" prop="dosage">
          <el-input v-model="planForm.dosage" placeholder="如「1 片」「5mg」，按医嘱填写" maxlength="50" />
        </el-form-item>
        <el-form-item label="每日次数与时间点" prop="timePoints">
          <div class="time-points">
            <el-time-picker
              v-for="(tp, i) in planForm.timePoints"
              :key="i"
              v-model="planForm.timePoints[i]"
              value-format="HH:mm"
              format="HH:mm"
              placeholder="HH:mm"
              style="width: 120px; margin-right: 8px; margin-bottom: 8px"
            />
            <el-button
              v-if="planForm.timePoints.length < 4"
              text
              type="primary"
              size="small"
              @click="addTimePoint"
            >+ 添加时间点</el-button>
            <el-button
              v-if="planForm.timePoints.length > 1"
              text
              size="small"
              @click="removeTimePoint(planForm.timePoints.length - 1)"
            >删除最后一个</el-button>
          </div>
        </el-form-item>
        <el-form-item label="与饭点关系" prop="mealRelation">
          <el-select v-model="planForm.mealRelation" style="width: 100%">
            <el-option v-for="o in MEAL_OPTIONS" :key="o.value" :label="o.label" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="开始日期" prop="startDate">
          <el-date-picker v-model="planForm.startDate" value-format="YYYY-MM-DD" type="date" placeholder="开始日期" style="width: 100%" />
        </el-form-item>
        <el-form-item label="结束日期（留空表示长期）" prop="endDate">
          <el-date-picker v-model="planForm.endDate" value-format="YYYY-MM-DD" type="date" placeholder="留空 = 长期用药" style="width: 100%" />
        </el-form-item>
        <el-form-item label="备注" prop="remark">
          <el-input v-model="planForm.remark" type="textarea" :rows="2" placeholder="如「医生让每天早饭吃一片」" maxlength="200" show-word-limit />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="planDialog = false">取消</el-button>
        <el-button type="primary" :loading="planSaving" @click="submitPlan">保存</el-button>
      </template>
    </el-dialog>

    <NlComplianceBar text="本页仅提供药品通用信息，不构成任何用药建议，请遵医嘱。" />

    <template #tabbar>
      <NlAppTabBar />
    </template>
  </NlPageShell>
</template>

<style scoped lang="scss">
@use '@/styles/variables.scss' as *;

.elder-tabs {
  display: flex;
  gap: 6px;
  padding: 0 var(--nl-gutter);
  overflow-x: auto;
  scrollbar-width: none;

  &::-webkit-scrollbar {
    display: none;
  }

  &__btn {
    flex: 0 0 auto;
    padding: 8px 14px;
    font-size: var(--nl-font-caption);
    font-weight: 500;
    color: var(--nl-text-2);
    background: var(--nl-bg-card);
    border: 1px solid var(--nl-border);
    border-radius: 999px;
    cursor: pointer;
    white-space: nowrap;

    &.is-active {
      color: var(--nl-text-inverse);
      background: var(--nl-primary);
      border-color: var(--nl-primary);
    }
  }
}

.med-tabs {
  display: flex;
  gap: 6px;
  padding: 0 var(--nl-gutter);

  &__btn {
    flex: 1;
    padding: 10px 0;
    font-size: var(--nl-font-body);
    font-weight: 500;
    color: var(--nl-text-2);
    background: var(--nl-bg-card);
    border: 1px solid var(--nl-border);
    border-radius: 10px;
    cursor: pointer;

    &.is-active {
      color: var(--nl-text-inverse);
      background: var(--nl-primary);
      border-color: var(--nl-primary);
    }
  }
}

.cal-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: var(--nl-space-3);

  &__nav {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    width: var(--nl-touch-min);
    height: var(--nl-touch-min);
    color: var(--nl-text-2);
    background: var(--nl-bg-card);
    border: 1px solid var(--nl-border);
    border-radius: 50%;
    cursor: pointer;
  }

  &__title {
    margin: 0;
  }
}

.cal-weeks {
  display: grid;
  grid-template-columns: repeat(7, 1fr);
  font-size: var(--nl-font-caption);
  color: var(--nl-text-2);
  text-align: center;

  &__cell {
    padding: 6px 0;
  }
}

.cal-grid {
  display: grid;
  grid-template-columns: repeat(7, 1fr);
  gap: 2px;
}

.cal-cell {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  height: 48px;
  border-radius: 8px;

  &.is-empty {
    height: 48px;
  }

  &.is-today {
    background: var(--nl-primary-light);
    border: 1.5px solid var(--nl-primary);

    .cal-cell__day {
      color: var(--nl-primary-text);
    }
  }

  &__day {
    font-size: var(--nl-font-body);
    color: var(--nl-text-1);
  }

  &__dots {
    display: flex;
    gap: 2px;
    padding: 0;
    margin: 2px 0 0;
    list-style: none;

    li {
      width: 4px;
      height: 4px;
      border-radius: 50%;
      background: var(--nl-success);

      &.is-taken { background: var(--nl-success); }
      &.is-late-taken { background: var(--nl-info); }
      &.is-pending { background: var(--nl-warning); }
      &.is-missed { background: var(--nl-danger); }
    }
  }
}

.cal-summary {
  padding: var(--nl-space-2) 0 0;
  font-size: var(--nl-font-caption);
}

.cal-legend {
  display: flex;
  gap: var(--nl-space-3);
  padding: var(--nl-space-2) 0 0;
  font-size: var(--nl-font-caption);
  color: var(--nl-text-2);

  .dot {
    display: inline-block;
    width: 8px;
    height: 8px;
    margin-right: 4px;
    border-radius: 50%;
  }
  .is-taken { background: var(--nl-success); }
  .is-late-taken { background: var(--nl-info); }
  .is-pending { background: var(--nl-warning); }
  .is-missed { background: var(--nl-danger); }
}

.med-list {
  display: flex;
  flex-direction: column;
  gap: var(--nl-space-3);
  padding: 0;
  margin: 0;
  list-style: none;
}

.med-item {
  padding: var(--nl-space-3);
  background: var(--nl-bg-card);
  border: 1px solid var(--nl-border);
  border-radius: var(--nl-radius-card);

  &__head {
    display: flex;
    align-items: flex-start;
    justify-content: space-between;
    gap: var(--nl-space-2);
  }

  &__desc {
    margin: var(--nl-space-2) 0 var(--nl-space-3);
    line-height: 1.6;
  }

  &__row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    margin-top: var(--nl-space-2);
  }

  &__act {
    display: flex;
    gap: 6px;
  }
}

/* 漏服三级触达（§5.3）：一级蓝 / 二级琥珀 / 三级红 + 图标，
   三档的底色、文字色、图标形状一一配套，不允许只换颜色不换图标。 */
.med-banner {
  display: flex;
  gap: var(--nl-space-2);
  align-items: flex-start;
  padding: var(--nl-space-2) var(--nl-space-3);
  margin: var(--nl-space-2) 0 0;
  font-size: var(--nl-font-caption);
  line-height: var(--nl-lh-caption);
  border-radius: var(--nl-radius-sm);

  &__icon {
    flex-shrink: 0;
    margin-top: 2px;
  }

  &__text {
    min-width: 0;

    strong {
      font-weight: 600;
    }
  }

  &.is-lv1 {
    color: var(--nl-state-active);
    background: var(--nl-state-active-bg);
  }

  &.is-lv2 {
    color: var(--nl-state-warn);
    background: var(--nl-state-warn-bg);
  }

  &.is-lv3 {
    color: var(--nl-state-danger);
    background: var(--nl-state-danger-bg);
  }
}

.plan-tip {
  margin: 0 0 var(--nl-space-3);
}

.notify-pref {
  padding: var(--nl-space-3);
  margin-bottom: var(--nl-space-3);
  background: var(--nl-bg-sunken);
  border-radius: var(--nl-radius-card);

  &__head {
    margin-bottom: var(--nl-space-1);
  }

  &__desc {
    margin: 0 0 var(--nl-space-2);
    line-height: 1.6;
  }

  &__row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: var(--nl-space-2);
    padding: var(--nl-space-2) 0;

    &:not(:last-child) {
      border-bottom: 1px dashed var(--nl-divider);
    }
  }

  &__label {
    display: flex;
    flex-direction: column;
    gap: 2px;
    min-width: 0;
  }
}

.plan-list {
  display: flex;
  flex-direction: column;
  gap: var(--nl-space-3);
  padding: 0;
  margin: 0;
  list-style: none;
}

.plan-item {
  padding: var(--nl-space-3);
  background: var(--nl-bg-card);
  border: 1px solid var(--nl-border);
  border-radius: var(--nl-radius-card);

  &__head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: var(--nl-space-2);
    margin-bottom: var(--nl-space-3);
  }

  &__ops {
    display: flex;
    justify-content: flex-end;
    gap: var(--nl-space-2);
    margin-top: var(--nl-space-2);
    padding-top: var(--nl-space-2);
    border-top: 1px dashed var(--nl-divider);
  }

  &__dl {
    display: grid;
    grid-template-columns: 60px 1fr;
    gap: 4px 12px;
    margin: 0;
    font-size: var(--nl-font-caption);
    color: var(--nl-text-2);

    dt {
      font-weight: 500;
      color: var(--nl-text-2);
    }

    dd {
      margin: 0;

      small {
        color: var(--nl-text-2);
      }
    }
  }
}

.plan-form {
  margin-top: var(--nl-space-3);
}

.time-points {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
}

.plan-add {
  width: 100%;
  margin-top: var(--nl-space-3);
}

/* V4 · P1-2 订单转入草稿：条目列表 + 逐项填入 */
.draft-list {
  display: flex;
  flex-direction: column;
  gap: var(--nl-space-2);
  margin: var(--nl-space-2) 0;
  padding: 0;
  list-style: none;
}

.draft-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--nl-space-2);
  padding: var(--nl-space-2) var(--nl-space-3);
  background: var(--nl-bg-sunken);
  border-radius: var(--nl-radius-card);

  &__body {
    min-width: 0;
  }

  &__unmatched {
    font-size: var(--nl-font-caption);
    font-weight: 400;
    color: var(--nl-warning-text);
  }
}

.draft-discard {
  margin-bottom: var(--nl-space-3);
}
</style>
