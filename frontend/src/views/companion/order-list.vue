<script setup>
/**
 * 陪诊员订单列表（M-15 · docs/design/design.md §1.2 P1）
 *
 * 数据来源：GET /order（listMyOrders，按当前角色自动返回陪诊员接的的单）
 *
 * 切 tab 直接查后端（传 OrderStatus 枚举名），不在前端做本地过滤；
 * 本地过滤只能筛出「已加载的那一页」。
 * 列表口径：姓名脱敏、不返回地址/备注（属后端刻意隐私设计）。
 */
import { ref, computed, onMounted, watch } from 'vue'
import { useRouter } from 'vue-router'
import { NlPageShell, NlAppTabBar, NlStatusChip, NlEmpty, NlSkeleton } from '@/components'
import { listMyOrders } from '@/api/order'
import { formatVisitTime, formatMoney } from '@/utils/format'
import { orderStatusText } from '@/utils/labels'

const router = useRouter()

const tab = ref('all')
const orders = ref([])
const loading = ref(false)
/** R4：列表加载失败（与「该 tab 下没有订单」区分） */
const loadError = ref(false)
const total = ref(0)

/**
 * 分页（P1-9）。
 *
 * 此前固定取 size=50，页面却没有分页控件 —— 订单超 50 的用户永远看不到第 51 条以后，
 * 页脚却写着「共 N 单」，那是个骗人的总数。现在把分页接上。
 */
const page = ref(1)
const size = 50
const totalPages = computed(() => Math.max(1, Math.ceil(total.value / size)))

/** tab key 即后端 OrderStatus 枚举名（'all' 除外）——文案取 utils/labels */
const tabs = [
  { key: 'all', label: '全部' },
  ...['ACCEPTED', 'IN_SERVICE', 'COMPLETED', 'REVIEWED'].map((key) => ({
    key,
    label: orderStatusText(key)
  }))
]

async function loadOrders() {
  loading.value = true
  try {
    const params = { page: page.value, size }
    if (tab.value !== 'all') params.status = tab.value
    const data = await listMyOrders(params)
    orders.value = data?.records || []
    total.value = data?.total || 0
    loadError.value = false
  } catch {
    orders.value = []
    total.value = 0
    loadError.value = true
  } finally {
    loading.value = false
  }
}

/** 切 tab 必须回到第 1 页：原页码在新 tab 下可能已经越界 */
watch(tab, () => {
  page.value = 1
  loadOrders()
})

/** 分页翻页 */
function onPageChange(p) {
  page.value = p
  loadOrders()
}

function view(o) {
  if (o.status === 'PENDING') {
    router.push('/companion/hall')
  } else {
    router.push(`/companion/execute/${o.id}`)
  }
}

const isEmpty = computed(() => !loading.value && !orders.value.length)

onMounted(loadOrders)
</script>

<template>
  <NlPageShell title="我的订单" :has-tabs="true" :back="false">
    <section class="filter-bar">
      <button
        v-for="t in tabs"
        :key="t.key"
        :class="['filter-bar__btn', { 'is-active': tab === t.key }]"
        @click="tab = t.key"
      >
        {{ t.label }}
      </button>
    </section>

    <NlSkeleton v-if="loading" :count="3" class="list-pad" />

    <NlEmpty
      v-else-if="loadError"
      type="network"
      title="订单列表加载失败"
      action-text="重试"
      @action="loadOrders"
    />

    <NlEmpty
      v-else-if="isEmpty"
      type="empty"
      title="暂无订单"
      description="去大厅看看有没有合适的订单"
    />

    <ul v-else role="list" class="orders">
      <li v-for="o in orders" :key="o.id" role="button" tabindex="0" class="order" @keydown.enter.prevent="view(o)" @keydown.space.prevent="view(o)" @click="view(o)">
        <div class="order__head">
          <NlStatusChip :status="o.status" :text="o.statusLabel" :dot="o.status === 'IN_SERVICE'" />
          <span class="order__fee is-num">{{ formatMoney(o.fee) }}</span>
        </div>
        <!-- ADR-0025：代办类订单没有医院 / 科室 -->
        <div class="order__hosp">{{ o.hospital || o.serviceTypeLabel }}</div>
        <div class="nl-caption nl-text-muted order__meta">
          <template v-if="o.hospital">{{ o.serviceTypeLabel }} · </template>
          <template v-if="o.department">{{ o.department }} · </template>
          <template v-if="o.elderName">{{ o.elderName }}</template>
          <template v-if="o.elderAge != null"> {{ o.elderAge }}岁</template>
          · {{ formatVisitTime(o.visitTime) }}
        </div>
        <div class="order__id is-num">{{ o.orderNo }}</div>
        <el-button v-if="o.status !== 'PENDING'" type="primary" plain @keydown.stop @click.stop="router.push(`/chat/${o.id}`)">联系对方</el-button>
      </li>
    </ul>

    <!-- 分页：接在列表之后，第 51 单往后不再不可达 -->
    <el-pagination
      v-if="total > size"
      class="order-pager"
      layout="prev, pager, next"
      :total="total"
      :page-size="size"
      :current-page="page"
      @current-change="onPageChange"
    />

    <p v-if="!loading && orders.length" class="nl-caption nl-text-weak list-foot">
      共 {{ total }} 单<template v-if="total > size"> · 第 {{ page }} / {{ totalPages }} 页</template>
    </p>

    <template #tabbar>
      <NlAppTabBar />
    </template>
  </NlPageShell>
</template>

<style scoped lang="scss">
@use '@/styles/variables.scss' as *;

.filter-bar {
  display: flex;
  gap: var(--nl-space-2);
  padding: 0 var(--nl-gutter);
  /*
   * 与家属端订单列表对齐：筛选项超出宽度时横向滚动而不是撑破页面，
   * 并用右侧渐隐提示「还有更多」（原先这里连 overflow-x 都没有，
   * 一旦筛选项变多就会把整页顶出横向滚动条）。
   */
  overflow-x: auto;
  scrollbar-width: none;
  mask-image: linear-gradient(to right, #000 calc(100% - 24px), transparent 100%);
  -webkit-mask-image: linear-gradient(to right, #000 calc(100% - 24px), transparent 100%);

  &::-webkit-scrollbar {
    display: none;
  }

  &__btn {
    min-height: 44px;
    padding: 0 14px;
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

.list-pad {
  padding: 0 var(--nl-gutter);
}

.orders {
  display: flex;
  flex-direction: column;
  gap: var(--nl-space-3);
  padding: 0 var(--nl-gutter);
  margin: 0;
  list-style: none;
}

.order {
  padding: var(--nl-space-3);
  background: var(--nl-bg-card);
  border: 1px solid var(--nl-border);
  border-radius: var(--nl-radius-card);
  cursor: pointer;

  &__head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    margin-bottom: var(--nl-space-2);
  }

  &__fee {
    font-size: var(--nl-font-h2);
    font-weight: 700;
    color: var(--nl-primary-text);
  }

  &__hosp {
    font-size: var(--nl-font-h3);
    font-weight: 600;
    color: var(--nl-text-1);
  }

  &__meta {
    margin-top: 4px;
  }

  &__id {
    margin-top: var(--nl-space-2);
    color: var(--nl-text-2);
    font-size: var(--nl-font-caption);
  }
}

.list-foot {
  margin: var(--nl-space-4) 0 0;
  text-align: center;
}

/* 分页控件居中 */
.order-pager {
  justify-content: center;
  margin-top: var(--nl-space-3);
}
</style>
