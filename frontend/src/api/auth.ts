import { request } from '@/utils/request'
import type { RegisterResponse, TokenResponse } from '@/api/types'

export interface LoginPayload {
  email: string
  password: string
}

export interface RegisterPayload {
  email: string
  password: string
  nickname: string
}

export function login(payload: LoginPayload): Promise<TokenResponse> {
  return request<TokenResponse>({ method: 'POST', url: '/auth/login', data: payload })
}

export function register(payload: RegisterPayload): Promise<RegisterResponse> {
  return request<RegisterResponse>({ method: 'POST', url: '/auth/register', data: payload })
}

export function refreshToken(refreshTokenValue: string): Promise<TokenResponse> {
  return request<TokenResponse>({ method: 'POST', url: '/auth/refresh', data: { refreshToken: refreshTokenValue } })
}

export function logout(refreshTokenValue: string): Promise<void> {
  return request<void>({ method: 'POST', url: '/auth/logout', data: { refreshToken: refreshTokenValue } })
}
