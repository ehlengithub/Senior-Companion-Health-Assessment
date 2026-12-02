<script setup>
/**
 * FavoriteCompanionCard · 我的常用陪诊员（V3.9）
 *
 * 对应 docs/api/02-elder-family.md §14 与 ADR-0026。
 *
 * 三件事必须写清楚：
 *   1. **这不是派单**。收藏只影响候选推荐的排序（熟识度维度），
 *      接单权始终在陪诊员手里 —— 文案里不得出现「已指派」「已分配」「自动派单」
 *      「系统已锁定」（ADR-0016 决策 4）。
 *   2. **不可接单的收藏保留并灰显**，不由前端或后端自动删除。休息中与健康证过期
 *      都是临时状态，自动删掉等于家属第二天回来发现名单空了。
 *   3. **不展示联系方式**。后端只给脱敏姓名，也没有手机号字段 —— 不要在前端
 *      拼「联系他」之类的入口；真正联系走接单后的订单详情与站内聊天。
 *
 * 消歧靠「服务区域 + 评分 + 服务过本老人 N 单」三项，不靠手机号尾号。
 */
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import NlCard from '@/components/NlCard.vue'
import NlEmpty from '@/components/NlEmpty.vue'
import NlSkeleton from '@/components/NlSkeleton.vue'
import NlAvatar from '@/components/NlAvatar.vue'
import { listFavoriteCompanions, removeFavoriteCompanion } from '@/api/user'

const props = defineProps({
  /** 老人档案 ID；为空时不请求（首页「当前就诊人」可能还没加载完） */
  elderId: { type: [Number, String], default: null },
  /** 最多展示几条（首页横向卡一屏能扫完） */
  limit: { type: Number, default: 5 },
  /** 是否展示「取消收藏」按钮（首页卡片给，只读场景可关） */
  removable: { type: Boolean, default: true }
})

const emit = defineEmits(['changed'])

const router = useRouter()

/** 空态的「下一步」：收藏入口在订单详情，直接把人带到我的订单 */
function goOrders() {
  router.push('/family/order')
}

/* 三态：Loading / Empty / Error —— 单块失败只降级本卡，不影响页面其余部分 */
const loading = ref(false)
const error = ref(false)
const items = ref([])
/** 正在取消的那一位（按钮 loading 三态：idle / loading / done） */
const removingId = ref(null)

const shown = computed(() => items.value.slice(0, props.limit))
const total = computed(() => items.value.length)

async function load() {
  if (!props.elderId) {
    items.value = []
    error.value = false
    loading.value = false
    return
  }
  loading.value = true
  error.value = false
  try {
    const data = await listFavoriteCompanions(props.elderId)
    items.value = Array.isArray(data) ? data : []
  } catch {
    items.value = []
    error.value = true
  } finally {
    loading.value = false
  }
}

/**
 * 取消收藏。
 *
 * 后端是幂等集合语义（不存在也返回成功），前端只需处理「网络真的失败」这一种：
 * 失败时**不本地删除**，让用户重试 —— 乐观删除会造成「界面删了但库里还在」的错觉。
 */
async function remove(item) {
  if (removingId.value) return
  removingId.value = item.companionId
  try {
    const data = await removeFavoriteCompanion(props.elderId, item.companionId)
    items.value = Array.isArray(data) ? data : []
    ElMessage.success('已取消收藏')
    emit('changed', items.value)
  } catch {
    // 拦截器已统一弹过后端 message（utils/request.js:113），这里不再重复弹。
    // 后端是幂等集合语义，走到这里基本是网络问题：**不本地删除**，
    // 让用户重试 —— 乐观删除会造成「界面删了但库里还在」的错觉。
  } finally {
    removingId.value = null
  }
}

watch(() => props.elderId, load, { immediate: true })

defineExpose({ reload: load })
</script>

<template>
  <NlCard title="我的常用陪诊员">
    <template #extra>
      <span class="nl-caption nl-text-muted">共 {{ total }} 位</span>
    </template>

    <NlSkeleton v-if="loading" :count="2" />

    <NlEmpty
      v-else-if="error"
      type="network"
      title="常用陪诊员加载失败"
      description="请检查网络后重试"
      action-text="重试"
      @action="load"
    />

    <NlEmpty
      v-else-if="!shown.length"
      type="empty"
      title="还没有收藏陪诊员"
      description="在订单详情的候选列表里点「收藏」，下次下单会优先推荐他"
      action-text="去我的订单"
      @action="goOrders"
    />

    <ul v-else class="fav" role="list">
      <li v-for="c in shown" :key="c.companionId" class="fav__item" :class="{ 'is-off': !c.available }">
        <NlAvatar :fallback="(c.companionName || '?').slice(0, 1)" :size="40" tone="warning" />

        <div class="fav__body">
          <div class="fav__head">
            <span class="fav__name">{{ c.companionName }}</span>
            <span v-if="c.level === 'PRIMARY'" class="fav__tag fav__tag--primary">
              {{ c.levelLabel || '指定为专属' }}
            </span>
          </div>

          <!-- 消歧三件套：服务区域 + 评分 + 服务过本老人 N 单（不含手机号） -->
          <div class="nl-caption nl-text-muted fav__meta">
            <span v-if="c.serviceArea">{{ c.serviceArea }}</span>
            <span v-if="c.score">评分 {{ c.score }}</span>
            <span v-if="c.servedThisElderCount > 0" class="fav__served">
              服务过本老人 {{ c.servedThisElderCount }} 单
            </span>
          </div>

          <p v-if="!c.available" class="fav__off nl-caption">
            {{ c.unavailableReason || '该陪诊员当前无法接单' }}
          </p>
        </div>

        <el-button
          v-if="removable"
          class="fav__btn"
          link
          type="info"
          :loading="removingId === c.companionId"
          :disabled="!!removingId && removingId !== c.companionId"
          @click="remove(c)"
        >
          取消收藏
        </el-button>
      </li>
    </ul>

    <!-- 合规口径：收藏只是推荐优先级，不是派单承诺 -->
    <p class="fav__note nl-caption nl-text-weak">
      收藏只影响推荐排序，最终仍由陪诊员本人确认接单。
    </p>
  </NlCard>
</template>

<style scoped lang="scss">
@use '@/styles/variables.scss' as *;

.fav {
  display: flex;
  flex-direction: column;
  margin: 0;
  padding: 0;
  list-style: none;

  &__item {
    display: flex;
    align-items: flex-start;
    gap: var(--nl-space-3);
    padding: var(--nl-space-3) 0;

    & + & {
      border-top: 1px solid var(--nl-border);
    }

    /* 不可接单：整行降透明度，但信息仍可读（保留不删是本功能的硬口径） */
    &.is-off {
      opacity: 0.6;
    }
  }

  &__body {
    flex: 1;
    min-width: 0;
  }

  &__head {
    display: flex;
    align-items: center;
    gap: var(--nl-space-2);
  }

  &__name {
    font-size: var(--nl-font-body);
    font-weight: 600;
    color: var(--nl-text-1);
  }

  &__tag {
    flex-shrink: 0;
    padding: 0 6px;
    border-radius: 4px;
    font-size: var(--nl-font-caption);
    line-height: 18px;

    &--primary {
      color: var(--nl-primary-text);
      background: var(--nl-primary-light);
    }
  }

  &__meta {
    display: flex;
    flex-wrap: wrap;
    gap: 4px var(--nl-space-2);
    margin-top: 2px;
  }

  &__served {
    color: var(--nl-primary);
  }

  &__off {
    margin: 4px 0 0;
    color: var(--nl-warning);
  }

  &__btn {
    flex-shrink: 0;
  }

  &__note {
    margin: 0;
  }
}

/* 老人模式：字号由根字号令牌自动放大；这里只补触控区 ——
   用全站统一的 --nl-touch-min（elderly.scss 会在 .elderly-mode 下把它调大），
   不写死 px：写死就会与其它页面的触控口径分叉。 */
:global(.elderly-mode) .fav__btn {
  min-height: var(--nl-touch-min);
  min-width: var(--nl-touch-min);
}
</style>
