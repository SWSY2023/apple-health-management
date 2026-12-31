/** Shared HTTP client: session cookies + in-memory CSRF token, shared by every API module. */

interface CsrfToken {
  token: string
  headerName: string
}

interface ProblemDetail {
  title?: string
  detail?: string
}

export class ApiError extends Error {
  constructor(
    message: string,
    public readonly status: number,
  ) {
    super(message)
    this.name = 'ApiError'
  }
}

export function getRequestErrorMessage(error: unknown) {
  return error instanceof Error ? error.message : '请求失败，请稍后重试。'
}

export const apiBaseUrl = (import.meta.env.VITE_API_BASE_URL ?? '').replace(/\/$/, '')
let csrfToken: CsrfToken | null = null

export async function request<T>(path: string, init: RequestInit = {}): Promise<T> {
  let response: Response
  try {
    response = await fetch(`${apiBaseUrl}${path}`, {
      ...init,
      credentials: 'include',
      cache: 'no-store',
      headers: { Accept: 'application/json', ...init.headers },
    })
  } catch (error) {
    if (error instanceof Error && error.name === 'AbortError') throw error
    throw new ApiError('无法连接健康数据服务，请检查后端是否运行及网络配置。', 0)
  }

  if (!response.ok) {
    if (response.status === 401 || response.status === 403) csrfToken = null
    const problem = (await response.json().catch(() => null)) as ProblemDetail | null
    const fallback =
      response.status === 401
        ? '登录已失效，请重新登录。'
        : response.status === 403
          ? '会话验证已失效，请重试。'
          : `请求失败（${response.status}），请稍后重试。`
    throw new ApiError(problem?.detail || problem?.title || fallback, response.status)
  }

  if (response.status === 204) return undefined as T
  try {
    return (await response.json()) as T
  } catch {
    throw new ApiError('服务返回的数据格式不正确，请检查 API 地址和代理配置。', response.status)
  }
}

async function refreshCsrfToken() {
  csrfToken = await request<CsrfToken>('/api/auth/csrf')
  return csrfToken
}

export async function mutate<T>(path: string, init: RequestInit = {}): Promise<T> {
  const csrf = csrfToken ?? (await refreshCsrfToken())
  try {
    return await request<T>(path, {
      ...init,
      method: 'POST',
      headers: { ...init.headers, [csrf.headerName]: csrf.token },
    })
  } catch (error) {
    // CSRF token 与会话不匹配（后端重启、会话轮换后缓存过期）时刷新令牌重试一次。
    if (error instanceof ApiError && error.status === 403) {
      csrfToken = null
      const fresh = await refreshCsrfToken()
      return request<T>(path, {
        ...init,
        method: 'POST',
        headers: { ...init.headers, [fresh.headerName]: fresh.token },
      })
    }
    throw error
  }
}

export function forgetCsrfToken() {
  csrfToken = null
}

export async function fetchCsrfToken() {
  return refreshCsrfToken()
}
