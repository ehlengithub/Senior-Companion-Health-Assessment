<script setup>
import { onMounted, watch } from 'vue'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import { useAppStore } from '@/store/modules/app'
import { useUserStore } from '@/store/modules/user'
import { applyRoleTheme } from '@/utils/theme'

/**
 * 应用根组件。
 *
 * 两件与「主题」相关的事都在这里收口，避免散落到各个 view：
 *
 *   1. 角色品牌色（《设计定位》v1.0 §2.1）：
 *      监听登录角色，把 `data-role` 写到 <html>，由 index.scss 切四端主色。
 *      放在根组件 + watch(immediate) 的好处是登录、登出、刷新、切号全覆盖，
 *      不需要在每个登录成功的地方手动调。
 *
 *   2. 适老化字号档位：
 *      el-config-provider 的 size 是 Element Plus 组件的整体档位
 *      （老人模式切 large）；更细的字号 / 对比度由 styles/elderly.scss
 *      覆盖 CSS 变量实现。
 */
const appStore = useAppStore()
const userStore = useUserStore()

watch(
  () => userStore.role,
  (role) => applyRoleTheme(role),
  { immediate: true }
)

onMounted(() => {
  appStore.initElderlyMode()
})
</script>

<template>
  <el-config-provider :locale="zhCn" :size="appStore.elementSize">
    <router-view />
  </el-config-provider>
</template>
