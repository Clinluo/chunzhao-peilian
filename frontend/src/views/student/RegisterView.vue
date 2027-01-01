<template>
  <main class="auth-page">
    <section class="pl-card auth-card">
      <h1 class="brand">注册账号</h1>
      <p class="subtitle">创建春招陪练账号，开始简历与模拟面试练习</p>

      <el-form ref="formRef" :model="form" :rules="rules" label-position="top" @submit.prevent="handleSubmit">
        <el-form-item label="邮箱" prop="email">
          <el-input v-model="form.email" type="email" autocomplete="email" placeholder="name@example.com"
                    :disabled="submitting" />
        </el-form-item>
        <el-form-item label="昵称" prop="nickname">
          <el-input v-model="form.nickname" maxlength="40" show-word-limit placeholder="最多 40 字"
                    :disabled="submitting" />
        </el-form-item>
        <el-form-item label="密码" prop="password">
          <el-input v-model="form.password" type="password" show-password autocomplete="new-password"
                    placeholder="8-72 位，同时包含字母和数字" :disabled="submitting" />
        </el-form-item>
        <el-form-item label="确认密码" prop="confirmPassword">
          <el-input v-model="form.confirmPassword" type="password" show-password autocomplete="new-password"
                    placeholder="再次输入密码" :disabled="submitting" @keyup.enter="handleSubmit" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" native-type="submit" class="submit-btn" size="large"
                     :loading="submitting" :disabled="submitting">
            注册
          </el-button>
        </el-form-item>
      </el-form>

      <p class="switch-tip">
        已有账号？
        <router-link to="/login">去登录</router-link>
      </p>
    </section>
  </main>
</template>

<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import type { FormInstance, FormRules } from 'element-plus'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const router = useRouter()
const formRef = ref<FormInstance>()
const submitting = ref(false)

const form = reactive({
  email: '',
  nickname: '',
  password: '',
  confirmPassword: ''
})

const rules: FormRules = {
  email: [
    { required: true, message: '请输入邮箱', trigger: 'blur' },
    { type: 'email', message: '邮箱格式不正确', trigger: 'blur' }
  ],
  nickname: [
    { required: true, message: '请输入昵称', trigger: 'blur' },
    { max: 40, message: '昵称不能超过 40 字', trigger: 'blur' }
  ],
  password: [
    { required: true, message: '请输入密码', trigger: 'blur' },
    { min: 8, max: 72, message: '密码长度需为 8-72 位', trigger: 'blur' },
    { pattern: /^(?=.*[A-Za-z])(?=.*\d).*$/, message: '密码需同时包含字母和数字', trigger: 'blur' }
  ],
  confirmPassword: [
    { required: true, message: '请再次输入密码', trigger: 'blur' },
    {
      validator: (_rule, value, callback) => {
        if (value !== form.password) {
          callback(new Error('两次输入的密码不一致'))
        } else {
          callback()
        }
      },
      trigger: 'blur'
    }
  ]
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
    await auth.register({
      email: form.email.trim(),
      nickname: form.nickname.trim(),
      password: form.password
    })
    ElMessage.success('注册成功，请登录')
    await router.replace({ path: '/login', query: { email: form.email.trim() } })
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
  font-size: 22px;
  font-weight: 600;
  color: var(--pl-primary);
}

.subtitle {
  margin: 0 0 20px;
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
