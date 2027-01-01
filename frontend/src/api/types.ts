/**
 * 与后端统一响应包络和 DTO 对齐（docs/04 第 1、2 节）。
 * 后端 Jackson 将 Long 序列化为字符串，因此所有 id 字段为 string。
 */
export interface ApiResponse<T> {
  code: number
  message: string
  data: T
  traceId?: string | null
}

export interface AuthUser {
  id: string
  nickname: string
  role: string
}

export interface TokenResponse {
  accessToken: string
  refreshToken: string
  tokenType: string
  expiresIn: number
  user: AuthUser
}

export interface RegisterResponse {
  userId: string
}

export interface QuotaSnapshot {
  date: string
  interviewLimit: number
  interviewUsed: number
  interviewRemaining: number
  diagLimit: number
  diagUsed: number
  diagRemaining: number
}

export interface MeResponse {
  id: string
  email: string
  nickname: string
  role: string
  quota: QuotaSnapshot
}

export interface NicknameResponse {
  id: string
  nickname: string
}

export interface PageResult<T> {
  list: T[]
  page: number
  size: number
  total: number
  hasMore: boolean
}

export type ParseStatus = 'PENDING' | 'PARSING' | 'PARSED' | 'FAILED'

export interface ResumeSummary {
  id: string
  fileName: string
  parseStatus: ParseStatus
  createdAt: string
}

export interface ResumeUploadResponse {
  id: string
  parseStatus: ParseStatus
  fileName: string
  duplicated: boolean
}

export interface ResumeDetail extends ResumeSummary {
  parseError?: string | null
  parsedJson?: Record<string, unknown> | null
}
