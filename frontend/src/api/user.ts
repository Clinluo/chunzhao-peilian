import { request } from '@/utils/request'
import type { MeResponse, NicknameResponse } from '@/api/types'

export function getMe(): Promise<MeResponse> {
  return request<MeResponse>({ method: 'GET', url: '/users/me' })
}

export function updateNickname(nickname: string): Promise<NicknameResponse> {
  return request<NicknameResponse>({ method: 'PATCH', url: '/users/me', data: { nickname } })
}
