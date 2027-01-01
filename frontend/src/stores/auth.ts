import { computed, ref } from 'vue'
import { defineStore } from 'pinia'
import { login as loginApi, logout as logoutApi, register as registerApi, type LoginPayload, type RegisterPayload } from '@/api/auth'
import { getMe } from '@/api/user'
import type { AuthUser, QuotaSnapshot, RegisterResponse, TokenResponse } from '@/api/types'
import { clearTokens, getAccessToken, getRefreshToken, setTokens } from '@/utils/request'

/** 认证状态：token 持久化 localStorage，用户信息与当日配额从 GET /users/me 拉取。 */
export const useAuthStore = defineStore('auth', () => {
  const accessToken = ref<string | null>(getAccessToken())
  const refreshToken = ref<string | null>(getRefreshToken())
  const user = ref<AuthUser | null>(null)
  const quota = ref<QuotaSnapshot | null>(null)

  const isAuthenticated = computed(() => Boolean(accessToken.value))

  function applyTokens(tokens: TokenResponse): void {
    accessToken.value = tokens.accessToken
    refreshToken.value = tokens.refreshToken
    user.value = tokens.user
    setTokens(tokens.accessToken, tokens.refreshToken)
  }

  async function login(payload: LoginPayload): Promise<void> {
    applyTokens(await loginApi(payload))
    await loadMe()
  }

  async function register(payload: RegisterPayload): Promise<RegisterResponse> {
    return registerApi(payload)
  }

  /** 拉取用户信息与配额；请求失败时由 request 拦截器提示并按需清理登录态。 */
  async function loadMe(): Promise<void> {
    if (!accessToken.value) {
      return
    }
    const me = await getMe()
    user.value = { id: me.id, nickname: me.nickname, role: me.role }
    quota.value = me.quota
  }

  async function logout(): Promise<void> {
    const rt = refreshToken.value
    try {
      if (rt) {
        await logoutApi(rt)
      }
    } finally {
      reset()
    }
  }

  function reset(): void {
    accessToken.value = null
    refreshToken.value = null
    user.value = null
    quota.value = null
    clearTokens()
  }

  return {
    accessToken,
    refreshToken,
    user,
    quota,
    isAuthenticated,
    applyTokens,
    login,
    register,
    loadMe,
    logout,
    reset
  }
})
