import { request } from '@/utils/request'
import type { PageResult, ResumeDetail, ResumeSummary, ResumeUploadResponse } from '@/api/types'

export interface UploadProgressHandler {
  (percent: number): void
}

export function uploadResume(file: File, onProgress?: UploadProgressHandler): Promise<ResumeUploadResponse> {
  const formData = new FormData()
  formData.append('file', file)
  return request<ResumeUploadResponse>({
    method: 'POST',
    url: '/resumes',
    data: formData,
    headers: { 'Content-Type': 'multipart/form-data' },
    onUploadProgress: (event) => {
      if (onProgress && event.total) {
        onProgress(Math.round((event.loaded / event.total) * 100))
      }
    }
  })
}

export function listResumes(page = 1, size = 20): Promise<PageResult<ResumeSummary>> {
  return request<PageResult<ResumeSummary>>({ method: 'GET', url: '/resumes', params: { page, size } })
}

export function getResume(id: string): Promise<ResumeDetail> {
  return request<ResumeDetail>({ method: 'GET', url: `/resumes/${id}` })
}

export function deleteResume(id: string): Promise<void> {
  return request<void>({ method: 'DELETE', url: `/resumes/${id}` })
}
