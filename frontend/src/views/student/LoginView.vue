<template>
  <main class="auth-page">
    <section class="pl-card auth-card">
      <h1 class="brand">春招陪练</h1>
      <p class="subtitle">Java 后端校招模拟面试 · 登录后上传简历</p>

      <el-form ref="formRef" :model="form" :rules="rules" label-position="top" @submit.prevent="handleSubmit">
        <el-form-item label="邮箱" prop="email">
          <el-input v-model="form.email" type="email" autocomplete="email" placeholder="name@example.com"
                    :disabled="submitting" />
        </el-form-item>
        <el-form-item label="密码" prop="password">
          <el-input v-model="form.password" type="password" show-password autocomplete="current-password"
                    placeholder="请输入密码" :disabled="submitting" @keyup.enter="handleSubmit" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" native-type="submit" class="submit-btn" size="large"
                     :loading="submitting" :disabled="submitting">
            登录
          </el-button>
        </el-form-item>
      </el-form>

      <p class="switch-tip">
        还没有账号？
        <router-link to="/register">立即注册</router-link>
      </p>
    </section>
  </main>
</template>

<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import type { FormInstance, FormRules } from 'element-plus'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const router = useRouter()
const route = useRoute()
const formRef = ref<FormInstance>()
const submitting = ref(false)

const form = reactive({
  email: (route.query.email as string | undefined) ?? '',
  password: ''
})

const rules: FormRules = {
  email: [
    { required: true, message: '请输入邮箱', trigger: 'blur' },
    { type: 'email', message: '邮箱格式不正确', trigger: 'blur' }
  ],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }]
}

async function handleSubmit(): Promise<void> {
  if (!formRef.value || submitting.value) {
    return
  }
  const valid = await formRef.value.validate().catch(() => false)
  if (!valid) {
    return
  }
  submitting.value = true
  try {
    await auth.login({ email: form.email.trim(), password: form.password })
    ElMessage.success('登录成功')
    const redirect = route.query.redirect as string | undefined
    await router.replace(redirect && redirect.startsWith('/') ? redirect : '/resumes')
  } catch {
    // 错误提示由 request 拦截器统一处理
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
.auth-page {
  min-height: 100dvh;
  display: grid;
  place-items: center;
  padding: 24px 16px;
  background: var(--pl-bg);
}

.auth-card {
  width: min(420px, 100%);
  padding: 28px 24px;
}

.brand {
  margin: 0 0 6px;
  font-size: 24px;
  font-weight: 600;
  color: var(--pl-primary);
}

.subtitle {
  margin: 0 0 24px;
  font-size: 13px;
  color: var(--pl-text-secondary);
}

.submit-btn {
  width: 100%;
}

.switch-tip {
  margin: 4px 0 0;
  text-align: center;
  font-size: 13px;
  color: var(--pl-text-secondary);
}

.switch-tip a {
  color: var(--pl-primary);
  text-decoration: none;
}
</style>
