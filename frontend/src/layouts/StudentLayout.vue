<template>
  <div class="student-layout">
    <header class="topbar">
      <div class="brand">春招陪练</div>
      <div class="topbar-right">
        <span class="nickname pl-break">{{ auth.user?.nickname || '同学' }}</span>
        <el-button text size="small" :loading="loggingOut" @click="handleLogout">退出</el-button>
      </div>
    </header>

    <main class="content">
      <router-view />
    </main>

    <nav class="bottom-nav" aria-label="主导航">
      <router-link to="/resumes" class="nav-item" :class="{ active: route.path === '/resumes' }">
        <span class="nav-title">简历</span>
      </router-link>
      <button type="button" class="nav-item" @click="comingSoon('模拟面试')">
        <span class="nav-title">面试</span>
      </button>
      <button type="button" class="nav-item" @click="comingSoon('社区')">
        <span class="nav-title">社区</span>
      </button>
      <button type="button" class="nav-item" @click="comingSoon('个人中心')">
        <span class="nav-title">我的</span>
      </button>
    </nav>
  </div>
</template>

<script setup lang="ts">
import { ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const router = useRouter()
const route = useRoute()
const loggingOut = ref(false)

async function handleLogout(): Promise<void> {
  loggingOut.value = true
  try {
    await auth.logout()
    await router.replace('/login')
  } finally {
    loggingOut.value = false
  }
}

function comingSoon(name: string): void {
  ElMessage.info(`${name}页面将在后续迭代上线`)
}
</script>

<style scoped>
.student-layout {
  min-height: 100dvh;
  display: flex;
  flex-direction: column;
  background: var(--pl-bg);
}

.topbar {
  position: sticky;
  top: 0;
  z-index: 10;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  height: 56px;
  padding: 0 16px;
  background: var(--pl-surface);
  border-bottom: 1px solid var(--pl-border);
}

.brand {
  font-size: 17px;
  font-weight: 600;
  color: var(--pl-primary);
}

.topbar-right {
  display: flex;
  align-items: center;
  gap: 4px;
  min-width: 0;
}

.nickname {
  max-width: 120px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 13px;
  color: var(--pl-text-secondary);
}

.content {
  flex: 1;
}

.bottom-nav {
  position: fixed;
  left: 0;
  right: 0;
  bottom: 0;
  z-index: 10;
  display: grid;
  grid-template-columns: repeat(4, 1fr);
  min-height: calc(56px + env(safe-area-inset-bottom));
  padding-bottom: env(safe-area-inset-bottom);
  background: var(--pl-surface);
  border-top: 1px solid var(--pl-border);
}

.nav-item {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
  min-height: 56px;
  padding: 4px;
  border: 0;
  background: transparent;
  color: var(--pl-text-secondary);
  font-size: 11px;
  text-decoration: none;
  cursor: pointer;
}

.nav-item.active {
  color: var(--pl-primary);
  font-weight: 600;
}

.nav-title {
  font-size: 14px;
  line-height: 1.4;
}
</style>
