<template>
  <main class="login-page">
    <section class="card">
      <h1 class="brand">春招陪练</h1>
      <p class="subtitle">Java 后端校招模拟面试 · 占位页面（W2 实现登录表单）</p>
    </section>
  </main>
</template>

<script setup lang="ts">
// 占位组件：仅用于验证脚手架可构建；W2 按 docs/06 第 8 节实现登录逻辑。
</script>

<style scoped>
.login-page {
  min-height: 100dvh;
  display: grid;
  place-items: center;
  padding: 24px;
  background: var(--pl-bg);
}

.card {
  width: min(420px, 100%);
  padding: 28px 24px;
  border: 1px solid var(--pl-border);
  border-radius: var(--pl-radius-lg);
  background: var(--pl-surface);
}

.brand {
  margin: 0 0 8px;
  font-size: 24px;
  font-weight: 600;
  color: var(--pl-text);
}

.subtitle {
  margin: 0;
  font-size: 14px;
  line-height: 1.6;
  color: var(--pl-text-secondary);
}
</style>
