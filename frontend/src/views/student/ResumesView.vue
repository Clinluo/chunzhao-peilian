<template>
  <div class="pl-page resumes-page">
    <h2 class="page-title">我的简历</h2>
    <QuotaBar :quota="auth.quota" />

    <section class="pl-card upload-card">
      <div class="card-head">
        <h3>上传简历</h3>
        <span class="pl-muted">支持 PDF / DOCX，不超过 5MB</span>
      </div>
      <input ref="fileInputRef" type="file" accept=".pdf,.docx" class="hidden-input" @change="onFileSelected" />
      <el-button type="primary" :loading="uploading" @click="fileInputRef?.click()">选择文件</el-button>
      <el-progress v-if="uploading" :percentage="uploadPercent" :stroke-width="6" class="upload-progress" />
      <p class="pl-muted hint">上传后自动解析简历档案；解析完成后可用于模拟面试与岗位匹配诊断。</p>
    </section>

    <section class="pl-card list-card">
      <div class="card-head">
        <h3>简历列表</h3>
        <el-button text size="small" :loading="loading" @click="fetchList()">刷新</el-button>
      </div>

      <el-skeleton v-if="loading && resumes.length === 0" :rows="3" animated />
      <div v-else-if="loadError" class="state-box">
        <p class="pl-muted">加载失败，请稍后重试</p>
        <el-button size="small" @click="fetchList()">重试</el-button>
      </div>
      <el-empty v-else-if="resumes.length === 0" description="还没有上传简历" />
      <ul v-else class="resume-list">
        <li v-for="item in resumes" :key="item.id" class="resume-item">
          <div class="resume-main pl-break">
            <div class="resume-name">{{ item.fileName }}</div>
            <div class="pl-muted resume-meta">{{ formatTime(item.createdAt) }}</div>
          </div>
          <div class="resume-actions">
            <el-tag :type="statusType(item.parseStatus)" size="small" effect="light">
              {{ statusLabel(item.parseStatus) }}
            </el-tag>
            <el-popconfirm title="确定删除这份简历吗？" confirm-button-text="删除" cancel-button-text="取消"
                           @confirm="handleDelete(item.id)">
              <template #reference>
                <el-button type="danger" text size="small">删除</el-button>
              </template>
            </el-popconfirm>
          </div>
        </li>
      </ul>
    </section>
  </div>
</template>

<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue'
import { deleteResume, listResumes, uploadResume } from '@/api/resume'
import type { ParseStatus, ResumeSummary } from '@/api/types'
import QuotaBar from '@/components/QuotaBar.vue'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const fileInputRef = ref<HTMLInputElement | null>(null)
const resumes = ref<ResumeSummary[]>([])
const loading = ref(false)
const loadError = ref(false)
const uploading = ref(false)
const uploadPercent = ref(0)
let pollTimer: number | null = null

/** 存在待解析/解析中记录时每 2 秒轮询一次，全部到终态后停止（docs/06 第 8 节）。 */
const hasParsing = computed(() => resumes.value.some((item) => item.parseStatus === 'PENDING' || item.parseStatus === 'PARSING'))

watch(hasParsing, (active) => {
  if (active && pollTimer === null) {
    pollTimer = window.setInterval(() => {
      void fetchList(true)
    }, 2000)
  } else if (!active && pollTimer !== null) {
    window.clearInterval(pollTimer)
    pollTimer = null
  }
}, { immediate: true })

onUnmounted(() => {
  if (pollTimer !== null) {
    window.clearInterval(pollTimer)
    pollTimer = null
  }
})

async function fetchList(silent = false): Promise<void> {
  if (!silent) {
    loading.value = true
  }
  try {
    const page = await listResumes(1, 50)
    resumes.value = page.list
    loadError.value = false
  } catch {
    loadError.value = true
  } finally {
    if (!silent) {
      loading.value = false
    }
  }
}

function validateFile(file: File): boolean {
  const lower = file.name.toLowerCase()
  if (!lower.endsWith('.pdf') && !lower.endsWith('.docx')) {
    ElMessage.error('仅支持 PDF 或 DOCX 格式的简历')
    return false
  }
  if (file.size > 5 * 1024 * 1024) {
    ElMessage.error('简历大小不能超过 5MB')
    return false
  }
  return true
}

async function onFileSelected(event: Event): Promise<void> {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  // 清空 value 使同一文件可重复选择
  input.value = ''
  if (!file || !validateFile(file) || uploading.value) {
    return
  }
  uploading.value = true
  uploadPercent.value = 0
  try {
    const result = await uploadResume(file, (percent) => {
      uploadPercent.value = percent
    })
    ElMessage.success(result.duplicated ? '该简历已存在，已复用已有记录' : '上传成功，正在解析')
    await fetchList()
  } catch {
    // 错误提示由 request 拦截器统一处理
  } finally {
    uploading.value = false
    uploadPercent.value = 0
  }
}

async function handleDelete(id: string): Promise<void> {
  try {
    await deleteResume(id)
    ElMessage.success('已删除')
    await fetchList()
  } catch {
    // 错误提示由 request 拦截器统一处理
  }
}

function statusLabel(status: ParseStatus): string {
  return {
    PENDING: '待解析',
    PARSING: '解析中',
    PARSED: '已解析',
    FAILED: '解析失败'
  }[status] ?? status
}

function statusType(status: ParseStatus): 'info' | 'warning' | 'success' | 'danger' {
  const types: Record<ParseStatus, 'info' | 'warning' | 'success' | 'danger'> = {
    PENDING: 'info',
    PARSING: 'warning',
    PARSED: 'success',
    FAILED: 'danger'
  }
  return types[status] ?? 'info'
}

function formatTime(value: string): string {
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) {
    return value
  }
  return date.toLocaleString('zh-CN', { hour12: false })
}

void fetchList()
</script>

<style scoped>
.page-title {
  margin: 4px 0 16px;
  font-size: 19px;
  font-weight: 600;
}

.upload-card,
.list-card {
  margin-bottom: 16px;
}

.card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 12px;
}

.card-head h3 {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
}

.hidden-input {
  display: none;
}

.upload-progress {
  margin-top: 12px;
}

.hint {
  margin: 10px 0 0;
}

.state-box {
  display: grid;
  justify-items: center;
  gap: 8px;
  padding: 20px 0;
}

.resume-list {
  margin: 0;
  padding: 0;
  list-style: none;
}

.resume-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 0;
  border-top: 1px solid var(--pl-border);
}

.resume-item:first-child {
  border-top: 0;
}

.resume-main {
  flex: 1;
  min-width: 0;
}

.resume-name {
  font-size: 14px;
  font-weight: 500;
}

.resume-meta {
  font-size: 12px;
  margin-top: 2px;
}

.resume-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}
</style>
