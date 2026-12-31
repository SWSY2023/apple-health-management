import { ref } from 'vue'
import { defineStore } from 'pinia'
import { healthApi } from '@/api/health'

/** 会话状态集中管理：布局、路由守卫和各页面共享同一份认证状态。 */
export const useAuthStore = defineStore('auth', () => {
  const authenticated = ref(false)
  const username = ref('')
  const sessionChecked = ref(false)
  const sessionError = ref('')

  async function checkSession(force = false) {
    if (sessionChecked.value && !force) return
    sessionError.value = ''
    try {
      const session = await healthApi.getSession()
      authenticated.value = session.authenticated
      username.value = session.authenticated ? (session.username ?? '') : ''
    } catch (error) {
      // 后端不可达等场景：保留未知状态，由页面自行展示错误。
      sessionError.value = error instanceof Error ? error.message : '请求失败，请稍后重试。'
    } finally {
      sessionChecked.value = true
    }
  }

  async function login(user: string, password: string) {
    await healthApi.login(user, password)
    authenticated.value = true
    username.value = user
    sessionChecked.value = true
  }

  async function logout() {
    try {
      await healthApi.logout()
    } finally {
      expire()
    }
  }

  async function changePassword(currentPassword: string, newPassword: string) {
    await healthApi.changePassword(currentPassword, newPassword)
    // 后端修改密码后会吊销所有会话；本地立即回到未认证状态，由调用方跳转登录页。
    expire()
    sessionChecked.value = true
    sessionError.value = ''
  }

  function expire() {
    authenticated.value = false
    username.value = ''
  }

  return {
    authenticated,
    username,
    sessionChecked,
    sessionError,
    checkSession,
    login,
    logout,
    changePassword,
    expire,
  }
})
