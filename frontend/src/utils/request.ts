/**
 * 统一请求封装（docs/06 第 8 节步骤 2）：
 * - axios 实例 baseURL 为 /api/v1（本地 Vite 代理到 127.0.0.1:8081，生产由 Nginx 反代）；
 * - 请求拦截注入 Authorization: Bearer <accessToken>；
 * - 响应拦截统一判 code：code=0 解包 data，非 0 按错误码提示并抛 BizError；
 * - 401/20001 时用 refresh 单飞（并发共享同一次刷新）换取新 accessToken 并重放原请求，
 *   刷新失败清 token 并跳转登录页；
 * - 401/403/409/429 分别提示，网络异常给统一提示。
 */
import axios, { AxiosError, type AxiosRequestConfig, type InternalAxiosRequestConfig } from 'axios'
import type { ApiResponse, TokenResponse } from '@/api/types'

export const ACCESS_TOKEN_KEY = 'peilian.accessToken'
export const REFRESH_TOKEN_KEY = 'peilian.refreshToken'

/** 401 时无需尝试刷新的公开端点。 */
const AUTH_ENDPOINTS = ['/auth/login', '/auth/register', '/auth/refresh', '/auth/logout']

export class BizError extends Error {
  readonly code: number
  readonly httpStatus: number
  readonly data: unknown
  readonly traceId?: string | null

  constructor(code: number, message: string, httpStatus: number, data?: unknown, traceId?: string | null) {
    super(message)
    this.name = 'BizError'
    this.code = code
    this.httpStatus = httpStatus
    this.data = data
    this.traceId = traceId
  }
}

type RetryableConfig = InternalAxiosRequestConfig & { _retried?: boolean }

export function getAccessToken(): string | null {
  return localStorage.getItem(ACCESS_TOKEN_KEY)
}

export function getRefreshToken(): string | null {
  return localStorage.getItem(REFRESH_TOKEN_KEY)
}

export function setTokens(accessToken: string, refreshToken: string): void {
  localStorage.setItem(ACCESS_TOKEN_KEY, accessToken)
  localStorage.setItem(REFRESH_TOKEN_KEY, refreshToken)
}

export function clearTokens(): void {
  localStorage.removeItem(ACCESS_TOKEN_KEY)
  localStorage.removeItem(REFRESH_TOKEN_KEY)
}

const http = axios.create({
  baseURL: '/api/v1',
  timeout: 15000
})

http.interceptors.request.use((config: InternalAxiosRequestConfig) => {
  const token = getAccessToken()
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

/** 刷新单飞：同一时刻多个 401 请求只触发一次 POST /auth/refresh。 */
let inflightRefresh: Promise<string | null> | null = null

async function refreshAccessToken(): Promise<string | null> {
  if (inflightRefresh) {
    return inflightRefresh
  }
  const refreshToken = getRefreshToken()
  if (!refreshToken) {
    return null
  }
  inflightRefresh = (async () => {
    try {
      const response = await axios.post<ApiResponse<TokenResponse>>(
        '/api/v1/auth/refresh',
        { refreshToken },
        { timeout: 10000 }
      )
      if (response.data.code !== 0 || !response.data.data?.accessToken) {
        throw new Error(response.data.message || '刷新登录状态失败')
      }
      setTokens(response.data.data.accessToken, response.data.data.refreshToken)
      return response.data.data.accessToken
    } catch {
      clearTokens()
      return null
    } finally {
      inflightRefresh = null
    }
  })()
  return inflightRefresh
}

/** 由 main.ts 注入跳转逻辑，避免 request 与 router 相互依赖。 */
let unauthorizedHandler: ((redirect: string) => void) | null = null

export function setUnauthorizedHandler(handler: (redirect: string) => void): void {
  unauthorizedHandler = handler
}

function redirectToLogin(): void {
  if (window.location.pathname !== '/login' && window.location.pathname !== '/register') {
    unauthorizedHandler?.(window.location.pathname + window.location.search)
  }
}

function describeError(code: number, message: string, retryAfter: string | null): string {
  if (code === 10029) {
    return retryAfter ? `请求过于频繁，请 ${retryAfter} 秒后重试` : '请求过于频繁，请稍后再试'
  }
  if (code === 20029) {
    return '今日配额已用完，请明天再试'
  }
  if (code === 20001) {
    return '未登录或登录已过期，请重新登录'
  }
  if (code === 20003 || code === 20004) {
    return message || '无访问权限'
  }
  if (code === 10009) {
    return message || '操作冲突，请刷新后重试'
  }
  return message || '请求失败，请稍后重试'
}

http.interceptors.response.use(
  async (response) => {
    const body = response.data as ApiResponse<unknown>
    // 204 无响应体
    if (response.status === 204 || body == null) {
      return response
    }
    if (body.code === 0) {
      return response
    }

    const config = response.config as RetryableConfig
    const url = config.url ?? ''
    const isAuthEndpoint = AUTH_ENDPOINTS.some((endpoint) => url.includes(endpoint))
    if (response.status === 401 && body.code === 20001 && !config._retried && !isAuthEndpoint) {
      config._retried = true
      const newToken = await refreshAccessToken()
      if (newToken) {
        config.headers.Authorization = `Bearer ${newToken}`
        return http.request(config)
      }
      ElMessage.warning('登录已过期，请重新登录')
      redirectToLogin()
      throw new BizError(body.code, '登录已过期', 401, body.data, body.traceId)
    }

    const retryAfter = response.headers?.['retry-after'] as string | null | undefined
    const text = describeError(body.code, body.message, retryAfter ?? null)
    // 401 由安全链处理时 body 可能不是标准包络，此处兜底
    if (response.status === 401 && !isAuthEndpoint) {
      clearTokens()
      redirectToLogin()
    }
    ElMessage.error(text)
    throw new BizError(body.code, text, response.status, body.data, body.traceId)
  },
  (error: AxiosError<ApiResponse<unknown>>) => {
    if (error.response) {
      const status = error.response.status
      const body = error.response.data
      if (status === 401) {
        clearTokens()
        redirectToLogin()
        ElMessage.warning('登录已过期，请重新登录')
        throw new BizError(body?.code ?? 20001, '登录已过期', status, body?.data, body?.traceId)
      }
      const code = body?.code ?? status
      const text = describeError(code, body?.message ?? '',
        (error.response.headers?.['retry-after'] as string | undefined) ?? null)
      ElMessage.error(text)
      throw new BizError(code, text, status, body?.data, body?.traceId)
    }
    ElMessage.error('网络异常，请检查网络后重试')
    throw new BizError(-1, '网络异常', 0)
  }
)

/** 发起请求并解包统一响应体的 data。 */
export async function request<T>(config: AxiosRequestConfig): Promise<T> {
  const response = await http.request<ApiResponse<T>>(config)
  return (response.data?.data ?? undefined) as T
}
