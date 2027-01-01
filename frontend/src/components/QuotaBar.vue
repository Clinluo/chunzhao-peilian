<template>
  <section class="pl-card quota-bar">
    <div class="quota-head">
      <span class="quota-title">今日配额</span>
      <span class="pl-muted">{{ quota?.date || '—' }}</span>
    </div>
    <div v-if="quota" class="quota-items">
      <div class="quota-item">
        <div class="quota-line">
          <span>模拟面试</span>
          <strong>{{ quota.interviewRemaining }} / {{ quota.interviewLimit }}</strong>
        </div>
        <el-progress :percentage="percent(quota.interviewUsed, quota.interviewLimit)"
                     :stroke-width="6" :show-text="false" :color="barColor" />
      </div>
      <div class="quota-item">
        <div class="quota-line">
          <span>简历诊断</span>
          <strong>{{ quota.diagRemaining }} / {{ quota.diagLimit }}</strong>
        </div>
        <el-progress :percentage="percent(quota.diagUsed, quota.diagLimit)"
                     :stroke-width="6" :show-text="false" :color="barColor" />
      </div>
    </div>
    <div v-else class="pl-muted">配额信息加载中…</div>
  </section>
</template>

<script setup lang="ts">
import type { QuotaSnapshot } from '@/api/types'

defineProps<{ quota: QuotaSnapshot | null }>()

function percent(used: number, limit: number): number {
  if (limit <= 0) {
    return 100
  }
  return Math.min(100, Math.round((used / limit) * 100))
}

function barColor(percentage: number): string {
  return percentage >= 100 ? 'var(--pl-danger)' : 'var(--pl-primary)'
}
</script>

<style scoped>
.quota-bar {
  margin-bottom: 16px;
}

.quota-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
}

.quota-title {
  font-size: 14px;
  font-weight: 600;
}

.quota-items {
  display: grid;
  gap: 10px;
}

.quota-line {
  display: flex;
  justify-content: space-between;
  font-size: 13px;
  margin-bottom: 4px;
}

.quota-line strong {
  font-variant-numeric: tabular-nums;
}
</style>
