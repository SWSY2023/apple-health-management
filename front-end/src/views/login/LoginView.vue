<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AppIcon from '@/components/AppIcon.vue'
import { ApiError } from '@/api/health'
import { useAuthStore } from '@/stores/auth'

const router = useRouter()
const route = useRoute()
const auth = useAuthStore()
const username = ref('')
const password = ref('')
const passwordVisible = ref(false)
const loginError = ref('')
const loginPending = ref(false)
const hasAttempted = ref(false)
const displayedError = computed(
  () => loginError.value || (!hasAttempted.value && auth.sessionError),
)
const passwordChangedNotice = computed(() => route.query.passwordChanged === '1')

async function login() {
  if (loginPending.value || !username.value.trim() || !password.value) return
  loginPending.value = true
  hasAttempted.value = true
  loginError.value = ''
  try {
    await auth.login(username.value.trim(), password.value)
    auth.sessionError = ''
    const requested = typeof route.query.redirect === 'string' ? route.query.redirect : '/'
    const isLocalPath =
      requested.startsWith('/') && !requested.startsWith('//') && !requested.includes('\\')
    const destination = isLocalPath ? router.resolve(requested) : null
    await router.replace(
      destination?.matched.length && destination.name !== 'login' ? requested : '/',
    )
  } catch (error) {
    loginError.value =
      error instanceof ApiError && error.status === 401
        ? '用户名或密码不正确，请检查后重试。'
        : error instanceof Error
          ? error.message
          : '暂时无法登录，请稍后重试。'
  } finally {
    password.value = ''
    passwordVisible.value = false
    loginPending.value = false
  }
}
</script>

<template>
  <main class="login-page">
    <div class="login-shell">
      <section class="login-story" aria-labelledby="story-title">
        <a class="login-brand" href="/" aria-label="健康管理首页">
          <img class="brand-tile" src="/favicon.ico" alt="" width="48" height="48" />
          <span>健康<span class="brand-subtitle">HEALTH, IN BALANCE</span></span>
        </a>
        <div class="story-copy">
          <h1 id="story-title">关注身体。<br /><span>也关照自己。</span></h1>
          <p class="story-description">
            让每一次记录，成为了解自己的开始。<br class="desktop-break" />在日常里，看见健康的变化。
          </p>
        </div>
        <div class="wellness-art" aria-hidden="true">
          <div class="art-glow"></div>
          <div class="wellness-orbit orbit-outer"></div>
          <div class="wellness-orbit orbit-middle"></div>
          <div class="wellness-orbit orbit-inner"></div>
          <div class="art-heart"><AppIcon name="heart" :size="76" :stroke-width="1.25" /></div>
          <span class="art-spark spark-one"></span><span class="art-spark spark-two"></span>
          <span class="art-caption">向更好的自己，慢慢靠近。</span>
        </div>
        <p class="story-footer">你的健康，值得被好好记录。</p>
      </section>
      <section class="login-form-panel glass" aria-labelledby="login-title">
        <div class="form-heading">
          <span class="welcome-icon"><AppIcon name="user" :size="25" /></span>
          <h2 id="login-title">欢迎回来</h2>
          <p class="form-description">登录，继续你的健康记录。</p>
        </div>
        <form class="login-form" :aria-busy="loginPending" @submit.prevent="login">
          <p v-if="passwordChangedNotice" class="login-notice" role="status">
            <AppIcon name="check" :size="18" /><span>密码已修改，请使用新密码重新登录。</span>
          </p>
          <div class="form-field">
            <label for="login-username">用户名</label>
            <div class="input-wrap">
              <AppIcon name="user" :size="19" />
              <input
                id="login-username"
                v-model="username"
                name="username"
                type="text"
                autocomplete="username"
                autocapitalize="none"
                :spellcheck="false"
                placeholder="输入你的用户名"
                required
                :disabled="loginPending"
                :aria-describedby="displayedError ? 'login-error' : undefined"
              />
            </div>
          </div>
          <div class="form-field">
            <label for="login-password">密码</label>
            <div class="input-wrap">
              <AppIcon name="lock" :size="19" />
              <input
                id="login-password"
                v-model="password"
                name="password"
                :type="passwordVisible ? 'text' : 'password'"
                autocomplete="current-password"
                placeholder="输入你的密码"
                required
                :disabled="loginPending"
                :aria-describedby="displayedError ? 'login-error' : undefined"
              />
              <button
                class="password-toggle"
                type="button"
                :aria-label="passwordVisible ? '隐藏密码' : '显示密码'"
                :aria-pressed="passwordVisible"
                :disabled="loginPending"
                @click="passwordVisible = !passwordVisible"
              >
                <AppIcon :name="passwordVisible ? 'eye-off' : 'eye'" :size="19" />
              </button>
            </div>
          </div>
          <p v-if="displayedError" id="login-error" class="login-error" role="alert">
            <AppIcon name="alert" :size="18" /><span>{{ displayedError }}</span>
          </p>
          <button
            class="primary-button login-submit"
            type="submit"
            :disabled="loginPending || !username.trim() || !password"
          >
            <span v-if="loginPending" class="login-spinner" aria-hidden="true"></span>
            <span>{{ loginPending ? '正在登录…' : '登录' }}</span>
            <AppIcon v-if="!loginPending" name="arrow-right" :size="19" />
          </button>
        </form>
        <div class="account-note">
          <AppIcon name="shield" :size="17" />
          <p>使用本站账户登录。<br />你的记录，只为更好地了解自己。</p>
        </div>
      </section>
    </div>
    <p class="login-footer">HEALTH, IN BALANCE <span>·</span> 记录每一天，感受每一点变化。</p>
  </main>
</template>

<style scoped src="./LoginView.css"></style>
<style scoped src="./LoginResponsive.css"></style>
