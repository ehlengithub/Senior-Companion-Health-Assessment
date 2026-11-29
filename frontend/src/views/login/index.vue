<script setup>
/**
 * 登录页（M-01 · docs/design/design.md §1.2）
 *
 * - 布局：桌面 ≥768px 左右分栏（左 = 品牌叙事渐变面板 + 价值点，右 = 表单卡），
 *   移动端单列堆叠；断点与 useDevice 的 MOBILE_QUERY（max-width: 767px）同源
 * - 品牌块走 NlAuthBrand（三页共用单一来源）；标题/标语用插槽注入，
 *   保住 e2e 依赖的 .login__title
 * - 角色快速选择（4 角色卡片，选中切换对应演示账号）
 * - 表单：手机号 + 密码 + 图形验证码
 * - 底部：忘记密码 + 注册 + 免责文案
 * - 演示账号：仅 DEV 环境可见，避免生产包体里带默认口令
 */
import { reactive, ref, watch } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useUserStore, ROLE_LABELS } from '@/store/modules/user'
import { NlAuthBrand } from '@/components'
import { getCaptcha } from '@/api/auth'
import { resolveRedirect } from '@/router/index'

const router = useRouter()
const route = useRoute()
const userStore = useUserStore()

const formRef = ref()
/**
 * 提交中的 in-flight 锁。
 *
 * ⚠️ 必须**同步**置位（在任何 await 之前）：若等表单校验通过后才置位，
 * 两次调用会一起穿过 await，锁就形同虚设。而登录接口的验证码是**一次性**的
 * （后端 CaptchaServiceImpl 用 Redis getAndDelete 取出即删），
 * 第二次请求必然失败 —— 用户看到的是「验证码错误或已过期」，
 * 而密码其实是对的。
 */
const submitting = ref(false)
const captchaImage = ref('')

const form = reactive({
  username: '',
  password: '',
  captchaKey: '',
  captchaCode: '',
  /**
   * 「7 天内自动登录」默认勾选。
   *
   * <p>勾选 → 令牌存 localStorage（配合 7 天有效的 refreshToken，关掉浏览器再打开仍在）；
   * 不勾选 → 存 sessionStorage（关掉标签页即失效，更适合共用设备）。</p>
   *
   * <p>⚠️ 默认值必须是 <b>true</b>：这是本系统改动前的既有行为（令牌一律在 localStorage），
   * 默认关掉会让「换个标签页 / 从桌面图标重开」都要重新登录 —— 对要反复用的陪诊 App 是倒退。
   * 想更安全可以主动取消勾选。</p>
   */
  remember: true
})

const rules = {
  username: [{ required: true, message: '请输入手机号或用户名', trigger: 'blur' }],
  password: [
    { required: true, message: '请输入密码', trigger: 'blur' },
    { min: 6, max: 32, message: '密码长度为 6-32 位', trigger: 'blur' }
  ],
  captchaCode: [{ required: true, message: '请输入验证码', trigger: 'blur' }]
}

/**
 * 角色快速选择 —— 仅用于本地演示：选中后把对应种子账号填进表单，
 * 提交仍然走真实的 POST /api/auth/login（含图形验证码），不存在任何绕过登录的通道。
 * 预填只在 DEV 生效，生产构建不会带上种子账号。
 *
 * ⚠️ 卡片**不参与鉴权**：最终角色由后端按账号查库决定
 * （后端 LoginDTO 根本没有 role 字段，此前前端传的那个 role 会被 Jackson 静默丢弃）。
 * 所以卡片的作用只有一个 —— 省掉演示时手打账号。
 */
const ROLE_CARDS = [
  { role: 'ELDER',     label: '老年患者', hint: '只读视图 · 字号最大', tone: 'success', account: 'elder001' },
  { role: 'FAMILY',    label: '家属',     hint: '下单 · 绑定老人 · 看进度', tone: 'primary', account: 'fam001' },
  { role: 'COMPANION', label: '陪诊员',   hint: '抢单 · 6 节点打卡 · 收入', tone: 'warning', account: 'comp001' },
  { role: 'ADMIN',     label: '管理员',   hint: '数据看板 · 审资质 · 调纠纷', tone: 'purple', account: 'admin' }
]

/**
 * 桌面左栏的价值点 —— 文案与角色卡的提示语同源（不发明新话术），纯展示。
 * tone 对应三个角色的状态色浅底（见 design.md §2.2），移动端整块隐藏。
 */
const VALUE_POINTS = [
  { text: '家属远程下单 · 绑定老人 · 用药协同', tone: 'primary' },
  { text: '陪诊员接单打卡 · 6 节点全程可查', tone: 'warning' },
  { text: '老人只读视图 · 字号最大 · 一步直达', tone: 'success' }
]

const activeRole = ref('FAMILY')

/**
 * 把角色对应的演示账号填进表单（仅 DEV）。
 *
 * 注意：不能只依赖 watch(activeRole) —— 默认值就是 FAMILY，用户点击「家属」
 * 卡片时 activeRole 没有发生变化，watch 不触发，表单保持空白，看起来像点了没反应。
 * 因此 pickRole 里也要显式调用一次。
 */
function applyDemoAccount(role) {
  const card = ROLE_CARDS.find((c) => c.role === role)
  if (import.meta.env.DEV && card) {
    form.username = card.account
    // 口令来自 .env.development 的 VITE_DEMO_PASSWORD，不写死在源码里：
    // 演示账号只对本地种子数据有意义，但明文进版本库仍会成为「默认口令」的
    // 事实来源。生产构建里 import.meta.env.DEV 为 false，这段不会执行。
    form.password = import.meta.env.VITE_DEMO_PASSWORD || ''
  }
}

watch(activeRole, applyDemoAccount)

function pickRole(card) {
  activeRole.value = card.role
  applyDemoAccount(card.role)
  const label = ROLE_LABELS[card.role] || card.role
  ElMessage.info(`已切换到「${label}」演示账号，可在表单中直接登录`)
}

async function loadCaptcha() {
  try {
    const data = await getCaptcha()
    captchaImage.value = data?.captchaImage || ''
    form.captchaKey = data?.captchaKey || ''
  } catch {
    captchaImage.value = ''
    form.captchaKey = ''
    // ⚠️ 不能只把图置空就完事：用户只会看到一个「点击刷新」的灰框，
    // 完全不知道是验证码服务挂了还是自己手滑。给一句能行动的话。
    ElMessage.error('验证码加载失败，请点击图片重试')
  }
}

async function handleSubmit() {
  // ⚠️ in-flight 锁必须在任何 await 之前同步置位（见 submitting 的注释）
  if (submitting.value) return
  submitting.value = true
  try {
    const valid = await formRef.value?.validate().catch(() => false)
    if (!valid) return
    await userStore.login({
      username: form.username,
      password: form.password,
      captchaKey: form.captchaKey,
      captchaCode: form.captchaCode,
      // 「7 天内自动登录」：true → localStorage（配合 7 天有效的 refreshToken），
      // false → sessionStorage（关掉标签页即失效）。
      // 此前 form.remember 从未被读取，这个复选框点了没反应。
      remember: form.remember
    })
    ElMessage.success('登录成功')
    // ⚠️ redirect 必须过白名单（resolveRedirect）：它来自 URL query，
    // 可能指向站外地址、不存在的路径，或当前角色无权访问的页（如 FAMILY 指向后台）。
    // 不校验的话，登录后会被弹到一个无关页面或 404，用户以为登录出了问题。
    router.push(resolveRedirect(route.query.redirect, userStore.role))
  } catch {
    // 错误提示已在 axios 拦截器统一处理
  } finally {
    submitting.value = false
    form.captchaCode = ''
    await loadCaptcha()
  }
}

function goRegister() {
  router.push('/register')
}
function goForget() {
  router.push('/forget')
}

loadCaptcha()

/**
 * 演示项目：进入登录页即预填默认角色的账号密码。
 * `applyDemoAccount` 内部有 `import.meta.env.DEV` 守卫，生产构建不会被填入，
 * 因此不会泄露到生产包体。
 */
applyDemoAccount(activeRole.value)
</script>

<template>
  <div class="login">
    <!-- ==================== 品牌区：移动端页头 / 桌面端左栏 ==================== -->
    <aside class="login__aside">
      <NlAuthBrand class="login__brand">
        <template #title>
          <h1 class="login__title">银龄伴诊</h1>
        </template>
        <template #slogan>
          <p class="login__slogan">让每一次就医，都有温暖的陪伴</p>
        </template>
      </NlAuthBrand>

      <!-- 价值点：桌面左栏专属叙事；移动端隐藏，空间留给表单 -->
      <ul class="login__values" aria-label="平台核心能力">
        <li v-for="v in VALUE_POINTS" :key="v.text" class="login__value">
          <span class="login__value-dot" :class="`is-${v.tone}`" aria-hidden="true"></span>
          <span class="login__value-text">{{ v.text }}</span>
        </li>
      </ul>
    </aside>

    <!-- ==================== 登录卡片 ==================== -->
    <main class="login__main">
      <div class="login__card">
        <!-- 角色快速选择 -->
        <section class="login__roles" aria-label="快速选择身份">
          <p class="login__roles-title">请选择您的身份</p>
          <div class="login__roles-grid">
            <button
              v-for="r in ROLE_CARDS"
              :key="r.role"
              :class="['login__rolecard', `is-${r.tone}`, { 'is-active': activeRole === r.role }]"
              type="button"
              @click="pickRole(r)"
            >
              <span class="login__rolecard-label">{{ r.label }}</span>
              <span class="login__rolecard-hint">{{ r.hint }}</span>
            </button>
          </div>
        </section>

        <el-divider class="login__divider">或使用账号密码登录</el-divider>

        <!-- 表单 -->
        <el-form
          ref="formRef"
          :model="form"
          :rules="rules"
          size="large"
          label-position="top"
          @submit.prevent="handleSubmit"
        >
          <el-form-item label="手机号 / 用户名" prop="username">
            <el-input
              v-model="form.username"
              placeholder="请输入手机号或用户名"
              clearable
              autocomplete="username"
            >
              <template #prefix>
                <svg viewBox="0 0 16 16" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.6">
                  <rect x="2" y="2" width="12" height="12" rx="2" />
                  <path d="M5 6h6M5 8h6M5 10h3" stroke-linecap="round" />
                </svg>
              </template>
            </el-input>
          </el-form-item>

          <el-form-item label="密码" prop="password">
            <el-input
              v-model="form.password"
              type="password"
              placeholder="请输入密码"
              show-password
              autocomplete="current-password"
              @keydown.enter.prevent="handleSubmit"
            >
              <template #prefix>
                <svg viewBox="0 0 16 16" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.6">
                  <rect x="2" y="6" width="12" height="9" rx="2" />
                  <path d="M5 6V4a3 3 0 1 1 6 0v2" />
                </svg>
              </template>
            </el-input>
          </el-form-item>

          <el-form-item label="验证码" prop="captchaCode">
            <div class="login__captcha">
              <el-input
                v-model="form.captchaCode"
                placeholder="请输入右侧 4 位验证码"
                maxlength="4"
                @keydown.enter.prevent="handleSubmit"
              >
                <template #prefix>
                  <svg viewBox="0 0 16 16" width="16" height="16" fill="none" stroke="currentColor" stroke-width="1.6">
                    <path d="M9 2L5 6M7 2L3 6" stroke-linecap="round" />
                    <path d="M14 5v6a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V7" />
                    <text x="8" y="13" text-anchor="middle" font-size="6" fill="currentColor" font-family="serif" stroke="none">A?</text>
                  </svg>
                </template>
              </el-input>
              <div role="button" tabindex="0" class="login__captcha-img" title="点击更换验证码" @keydown.enter.prevent="loadCaptcha" @keydown.space.prevent="loadCaptcha" @click="loadCaptcha">
                <img v-if="captchaImage" :src="captchaImage" alt="验证码" />
                <span v-else class="login__captcha-empty">点击刷新</span>
              </div>
            </div>
          </el-form-item>

          <div class="login__row">
            <!--
              「记住我」不是死控件：勾选 → 令牌存 localStorage（配合 7 天有效的 refreshToken，
              关掉浏览器再打开仍在）；不勾选 → 存 sessionStorage（关掉标签页即失效）。
              实现见 frontend/src/utils/auth.js 的 targetStore()。
            -->
            <el-checkbox
              v-model="form.remember"
              size="default"
              title="勾选后 7 天内免登录（令牌保存在本机浏览器）"
            >
              7 天内自动登录
            </el-checkbox>
            <el-link type="primary" underline="never" @click="goForget">忘记密码？</el-link>
          </div>

          <!--
            提交按钮绑 :loading —— Element Plus 在 loading 时会自动禁用按钮。
            ⚠️ 但真正防住「重复提交」的是 handleSubmit 里的 submitting 锁：
            它在第一次 await 之前同步置位，两次调用只会有一次真正发出请求。
          -->
          <el-button
            type="primary"
            size="large"
            round
            class="login__submit"
            :loading="submitting"
            @click="handleSubmit"
          >
            登 录
          </el-button>

          <div class="login__hint">
            还没有账号？
            <el-link type="primary" underline="never" @click="goRegister">立即注册</el-link>
          </div>
        </el-form>
      </div>
    </main>

    <!-- ==================== 底部免责 ==================== -->
    <footer class="login__footer">
      <p>银龄伴诊 · 软件工程课程设计</p>
      <p class="login__footer-tip">
        本平台仅提供就医陪诊与用药协同管理，不构成任何医疗诊断或用药建议。
      </p>
    </footer>
  </div>
</template>

<style scoped lang="scss">
@use '@/styles/variables.scss' as *;

.login {
  display: flex;
  flex-direction: column;
  min-height: 100vh;
  /* dvh 兜底移动端地址栏收展；不支持的浏览器走上一行 */
  min-height: 100dvh;
  background: linear-gradient(180deg, var(--nl-primary-ghost) 0%, var(--nl-bg) 320px);

  /* ---- 品牌区：移动端 = 页头；≥768px 变左栏（见底部媒体查询） ---- */
  &__aside {
    display: flex;
    flex-direction: column;
    align-items: center;
    padding: var(--nl-space-8) var(--nl-space-4) var(--nl-space-5);
  }

  &__title {
    margin: var(--nl-space-3) 0 0;
    font-size: var(--nl-font-display);
    line-height: var(--nl-lh-display);
    font-weight: 700;
    letter-spacing: 1px;
    color: var(--nl-text-1);
  }

  &__slogan {
    margin: var(--nl-space-1) 0 0;
    font-size: var(--nl-font-caption);
    line-height: var(--nl-lh-caption);
    color: var(--nl-text-2);
    letter-spacing: 0.5px;
  }

  /* 价值点列表：移动端整块隐藏 */
  &__values {
    display: none;
  }

  &__value-dot {
    flex-shrink: 0;
    width: 8px;
    height: 8px;
    border-radius: $nl-radius-pill;

    &.is-primary { background: var(--nl-primary-light); }
    &.is-success { background: var(--nl-success-bg); }
    &.is-warning { background: var(--nl-warning-bg); }
  }

  &__value-text {
    font-size: var(--nl-font-body);
    line-height: var(--nl-lh-body);
  }

  /* ---- 登录卡片 ---- */
  &__main {
    width: 100%;
    padding: 0 var(--nl-space-4) var(--nl-space-5);
  }

  &__card {
    width: 100%;
    max-width: 440px;
    margin: 0 auto;
    padding: var(--nl-space-5);
    background: var(--nl-bg-card);
    border: 1px solid var(--nl-border);
    border-radius: $nl-radius-card;
  }

  &__roles {
    margin-bottom: var(--nl-space-4);
  }

  &__roles-title {
    margin: 0 0 var(--nl-space-3);
    font-size: var(--nl-font-caption);
    line-height: var(--nl-lh-caption);
    color: var(--nl-text-2);
  }

  &__roles-grid {
    display: grid;
    /* 移动端 2×2：390px 下 4 列每卡只剩 ~82px，提示语挤成竖条 */
    grid-template-columns: repeat(2, 1fr);
    gap: var(--nl-space-2);
  }

  &__rolecard {
    display: flex;
    flex-direction: column;
    gap: 2px;
    align-items: center;
    justify-content: center;
    /* 原生 button 是独立触控目标：48px 下限（老人模式同为 48） */
    min-height: var(--nl-touch-min);
    padding: var(--nl-space-2) var(--nl-space-1);
    background: var(--nl-bg-sunken);
    /* 未选中态也给一条浅边框：纯靠 bg-sunken 与白卡的 1 档色差，卡片边界几乎不可见 */
    border: 1.5px solid var(--nl-divider);
    border-radius: $nl-radius-btn;
    cursor: pointer;
    /* 只过渡确实会变的属性：transition:all 会把不相关的属性也卷进补间 */
    transition:
      transform 0.18s,
      border-color 0.18s,
      background-color 0.18s;

    &:hover {
      transform: translateY(-1px);
      border-color: var(--nl-border-strong);
    }

    &.is-primary.is-active { background: var(--nl-primary-light);  border-color: var(--nl-primary);  }
    &.is-success.is-active { background: var(--nl-success-bg);   border-color: var(--nl-success); }
    &.is-warning.is-active { background: var(--nl-warning-bg);   border-color: var(--nl-warning); }
    &.is-purple.is-active  { background: var(--nl-purple-bg);    border-color: var(--nl-purple);  }
  }

  &__rolecard-label {
    font-size: var(--nl-font-caption);
    font-weight: 600;
    color: var(--nl-text-1);
  }

  &__rolecard-hint {
    font-size: var(--nl-font-caption);
    line-height: 1.3;
    color: var(--nl-text-2);
    text-align: center;
    display: none; /* 卡片太小时隐藏，避免拥挤 */
  }

  &__divider {
    margin: var(--nl-space-3) 0 var(--nl-space-4);

    :deep(.el-divider__text) {
      font-size: var(--nl-font-caption);
      color: var(--nl-text-2);
    }
  }

  &__captcha {
    display: flex;
    gap: 10px;
    width: 100%;
  }

  &__captcha-img {
    display: flex;
    flex-shrink: 0;
    align-items: center;
    justify-content: center;
    width: 120px;
    /* 可点击的验证码图是独立触控目标，44px 是 WCAG 2.2 / Apple HIG 下限 */
    height: 44px;
    overflow: hidden;
    cursor: pointer;
    background: var(--nl-bg-sunken);
    border: 1px solid var(--nl-border);
    border-radius: $nl-radius-input;

    img {
      width: 100%;
      height: 100%;
      object-fit: cover;
    }
  }

  &__captcha-empty {
    font-size: var(--nl-font-caption);
    color: var(--nl-text-2);
  }

  &__row {
    display: flex;
    align-items: center;
    justify-content: space-between;
    margin-bottom: var(--nl-space-4);
  }

  &__submit {
    width: 100%;
    font-size: var(--nl-font-h3);
    font-weight: 500;
  }

  &__hint {
    margin-top: var(--nl-space-4);
    font-size: var(--nl-font-caption);
    color: var(--nl-text-2);
    text-align: center;
  }

  &__footer {
    margin-top: auto;
    padding: var(--nl-space-4) var(--nl-space-4) var(--nl-space-6);
    text-align: center;

    p {
      margin: var(--nl-space-1) 0;
      font-size: var(--nl-font-caption);
      line-height: var(--nl-lh-caption);
      color: var(--nl-text-2);
    }
  }

  &__footer-tip {
    max-width: 360px;
    margin-inline: auto;
    color: var(--nl-text-2);
  }
}

/* ==================== 桌面端 ≥768px：左右分栏 ====================
   左栏品牌叙事（渐变面板）填满超宽屏的两侧空白；断点与 useDevice 的
   MOBILE_QUERY（max-width: 767px）、NlDesktopShell 激活点同源。 */
@media (min-width: 768px) {
  .login {
    display: grid;
    grid-template-columns: minmax(320px, 5fr) 7fr;
    grid-template-rows: minmax(0, 1fr) auto;
    grid-template-areas:
      'aside main'
      'aside footer';
    background: var(--nl-bg);
  }

  .login__aside {
    grid-area: aside;
    align-items: flex-start;
    justify-content: center;
    padding: var(--nl-space-8);
    /* 不用官方 --nl-primary-gradient（#3d7ede 起笔）：135deg 面板左上是浅端，
       白字/浅蓝字在 13-16px 档压不住 4.5:1；改用 primary-dark 起笔的加深版，
       最浅处 #1f5fbf 对白字也有 6.09:1 */
    background: linear-gradient(135deg, var(--nl-primary-dark) 0%, var(--nl-primary) 100%);

    /* 品牌块翻白：白底 logo 盒 + 主色心形（眼睛透白）。
       双类名压过组件自身的单类名规则，不依赖样式注入顺序 */
    :deep(.nl-auth-brand__logo) { background: var(--nl-bg-card); }
    :deep(.nl-auth-brand__heart) { fill: var(--nl-primary); }
    :deep(.nl-auth-brand__eyes) { stroke: var(--nl-text-inverse); }
  }

  .login .login__brand {
    align-items: flex-start;
    text-align: left;
  }

  .login__title {
    color: var(--nl-text-inverse);
  }

  .login__slogan {
    /* 面板渐变换成 primary-dark 起笔后，浅蓝字换纯白：13px caption 也要过 4.5:1 */
    color: var(--nl-text-inverse);
  }

  .login__values {
    display: flex;
    flex-direction: column;
    gap: var(--nl-space-4);
    width: 100%;
    max-width: 320px;
    margin: var(--nl-space-6) 0 0;
    padding: 0;
    list-style: none;
  }

  .login__value {
    display: flex;
    align-items: center;
    gap: var(--nl-space-3);
  }

  .login__value-text {
    color: var(--nl-text-inverse);
  }

  .login__main {
    grid-area: main;
    display: flex;
    align-items: center;
    justify-content: center;
    padding: var(--nl-space-8) var(--nl-space-6);
  }

  .login__footer {
    grid-area: footer;
    margin-top: 0;
    padding: 0 var(--nl-space-6) var(--nl-space-5);
  }

  .login__footer-tip {
    /* 桌面放宽到一行放下：360px 会把免责文案折成两行居中，观感破碎 */
    max-width: 480px;
  }

  .login__roles-grid {
    grid-template-columns: repeat(4, 1fr);
  }

  .login__rolecard-hint {
    display: block;
  }
}
</style>
