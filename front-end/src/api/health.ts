import { ApiError, fetchCsrfToken, forgetCsrfToken, mutate, request } from './client'

export { ApiError }

export interface Session {
  authenticated: boolean
  username: string | null
}

export interface BodyComposition {
  date: string
  bodyWeight: number
  bodyFatPercentage: number | null
  leanBodyMass: number | null
  source: string
  measuredAt: string | null
}

export interface SyncStatus {
  lastSuccessfulSyncAt: string | null
  latestMeasurementAt: string | null
  sampleCount: number
  measurementDays: number
}

export const healthApi = {
  getSession: () => request<Session>('/api/auth/session'),

  async login(username: string, password: string) {
    try {
      await mutate<{ authenticated: true }>('/api/auth/login', {
        headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
        body: new URLSearchParams({ username, password }),
      })
    } catch (error) {
      // 其他标签页可能已用同一浏览器 Cookie 登录（会话被轮换），此时登录接口会 403。
      // 校验会话：已认证则视为登录成功，避免用户被卡在登录页。
      if (error instanceof ApiError && error.status === 403) {
        const session = await request<Session>('/api/auth/session')
        if (session.authenticated) {
          return
        }
      }
      throw error
    }
    // Spring Security 登录成功后轮换 CSRF token，立即重新获取。
    forgetCsrfToken()
    await fetchCsrfToken()
  },

  async logout() {
    await mutate('/api/auth/logout')
    forgetCsrfToken()
  },

  /** 修改成功后后端会吊销所有会话，调用方需要重新登录。 */
  changePassword(currentPassword: string, newPassword: string) {
    return mutate<void>('/api/auth/password', {
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ currentPassword, newPassword }),
    })
  },

  getBodyComposition(from?: string, to?: string) {
    const query = new URLSearchParams()
    if (from) query.set('from', from)
    if (to) query.set('to', to)
    const suffix = query.size ? `?${query}` : ''
    return request<BodyComposition[]>(`/api/body-composition${suffix}`)
  },

  getSyncStatus: () => request<SyncStatus>('/api/health/sync-status'),
}
