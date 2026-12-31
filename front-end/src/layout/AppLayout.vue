<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AppIcon from '@/components/AppIcon.vue'
import { useAuthStore } from '@/stores/auth'
import { useAppearanceStore } from '@/stores/appearance'
import AppNavigation from './AppNavigation.vue'
import AccountDialog from './AccountDialog.vue'
import PreferencesDialog from './PreferencesDialog.vue'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const appearance = useAppearanceStore()
const logoutPending = ref(false)
const logoutError = ref('')
const preferences = ref<InstanceType<typeof PreferencesDialog> | null>(null)
const account = ref<InstanceType<typeof AccountDialog> | null>(null)
const currentTitle = computed(() => (route.meta.title as string | undefined) ?? '健康总览')
const userInitial = computed(() => Array.from(auth.username || '我')[0]?.toUpperCase() ?? '我')

async function logout() {
  if (logoutPending.value) return
  logoutPending.value = true
  logoutError.value = ''
  try {
    await auth.logout()
    await router.replace('/login')
  } catch (error) {
    logoutError.value = error instanceof Error ? error.message : '退出登录失败，请重试。'
    // A failed request can leave the server cookie active. Stay here so the user can retry.
    await auth.checkSession(true)
    if (!auth.authenticated && !auth.sessionError) await router.replace('/login')
  } finally {
    logoutPending.value = false
  }
}

function toggleAppearance(event: MouseEvent) {
  if (event.currentTarget instanceof HTMLElement) {
    void appearance.toggleTheme(event.currentTarget)
  }
}
</script>

<template>
  <div class="app-layout">
    <a class="skip-link primary-button" href="#main-content">跳转到主要内容</a>
    <aside class="app-sidebar glass" aria-label="主导航">
      <div class="sidebar-content">
        <RouterLink class="brand" to="/dashboard" aria-label="健康管理首页">
          <img class="brand-mark" src="/favicon.ico" width="45" height="45" alt="" />
          <span class="brand-text"><strong>健康</strong></span>
        </RouterLink>
        <div class="nav-caption">我的健康空间</div>
        <AppNavigation />
        <button class="preferences-entry" type="button" @click="preferences?.open()">
          <AppIcon name="settings" :size="19" /><span>外观与显示</span
          ><AppIcon name="chevron-right" :size="15" />
        </button>
      </div>
      <div class="sidebar-user">
        <button
          class="user-avatar"
          type="button"
          aria-label="查看账户信息"
          title="查看账户信息"
          @click="account?.open()"
        >
          {{ userInitial }}
        </button>
        <span class="user-info"
          ><strong>{{ auth.username || '我的账户' }}</strong
          ><small>个人健康账户</small></span
        >
        <button
          class="icon-button logout-button"
          type="button"
          :disabled="logoutPending"
          :aria-label="logoutPending ? '正在退出' : '退出登录'"
          :title="logoutPending ? '正在退出' : '退出登录'"
          @click="logout"
        >
          <AppIcon
            :name="logoutPending ? 'refresh' : 'logout'"
            :size="18"
            :class="{ spin: logoutPending }"
          />
        </button>
      </div>
    </aside>

    <div class="app-workspace">
      <header class="app-topbar">
        <div class="breadcrumb">
          <span class="desktop-breadcrumb">我的健康空间</span
          ><AppIcon class="desktop-breadcrumb" name="chevron-right" :size="13" /><span>{{
            currentTitle
          }}</span>
        </div>
        <div class="topbar-actions">
          <span class="personal-label"><span />个人空间</span>
          <button
            type="button"
            class="icon-button appearance-shortcut"
            :aria-label="appearance.isDark ? '切换到浅色模式' : '切换到深色模式'"
            :title="appearance.isDark ? '切换到浅色模式' : '切换到深色模式'"
            :disabled="appearance.themeTransitionPending"
            @click="toggleAppearance"
          >
            <AppIcon :name="appearance.isDark ? 'moon' : 'sun'" :size="18" />
          </button>
        </div>
      </header>
      <main id="main-content" class="app-content" tabindex="-1">
        <div v-if="auth.sessionError" class="state-message session-alert" role="alert">
          <AppIcon name="alert" /><span>{{ auth.sessionError }}</span
          ><button class="glass-button" type="button" @click="auth.checkSession(true)">
            重试连接
          </button>
        </div>
        <div v-if="logoutError" class="state-message session-alert" role="alert">
          <AppIcon name="alert" /><span>{{ logoutError }}</span
          ><button class="glass-button" type="button" :disabled="logoutPending" @click="logout">
            重试退出
          </button>
        </div>
        <RouterView />
        <footer class="app-footer">
          <span>照顾自己，从了解自己开始。</span
          ><span><AppIcon name="lock" :size="12" /> 你的专属健康空间</span>
        </footer>
      </main>
    </div>

    <AppNavigation mobile @preferences="preferences?.open()" />
    <PreferencesDialog
      ref="preferences"
      :user-initial="userInitial"
      :logout-pending="logoutPending"
      @open-account="account?.open()"
      @logout="logout"
    />
    <AccountDialog ref="account" :user-initial="userInitial" />
  </div>
</template>

<style scoped src="./AppLayout.css"></style>
