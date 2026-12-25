<template>
  <div class="login-container">
    <div class="login-box">
      <h1 class="title">IoT-Lab</h1>

      <el-form
        ref="loginFormRef"
        :model="loginForm"
        :rules="loginRules"
        class="login-form"
        size="large"
        @keyup.enter="handleLogin"
      >
        <el-form-item prop="account">
          <el-input v-model="loginForm.account" placeholder="请输入用户名" clearable :prefix-icon="User" />
        </el-form-item>

        <el-form-item prop="password">
          <el-input
            v-model="loginForm.password"
            type="password"
            placeholder="请输入密码"
            show-password
            clearable
            :prefix-icon="Lock"
          />
        </el-form-item>

        <el-form-item>
          <el-button type="primary" class="login-btn" :loading="loading" @click="handleLogin">
            {{ loading ? '登录中...' : '登 录' }}
          </el-button>
        </el-form-item>
      </el-form>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, reactive } from 'vue'
import type { FormInstance } from 'element-plus'
import { User, Lock } from '@element-plus/icons-vue'
// 保留模板表单供后续认证页面使用。当前没有登录路由或模拟身份。
defineProps<{ loading: boolean }>()
const emit = defineEmits<{ submit: [credentials: { account: string; password: string }] }>()

const loginFormRef = ref<FormInstance | null>(null)

const loginForm = reactive({
  account: '',
  password: '',
})

const loginRules = {
  account: [
    { required: true, message: '请输入用户名', trigger: 'blur' },
    { min: 2, max: 50, message: '用户名长度为 2-50 个字符', trigger: 'blur' },
  ],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }],
}

const handleLogin = async () => {
  if (!loginFormRef.value) return
  await loginFormRef.value.validate((valid) => {
    if (valid) emit('submit', { ...loginForm })
  })
}
</script>

<style scoped>
.login-container {
  display: flex;
  justify-content: center;
  align-items: center;
  min-height: 100vh;
  background: linear-gradient(135deg, #001529 0%, #1a3a6b 100%);
}

.login-box {
  width: 420px;
  background: rgba(255, 255, 255, 0.97);
  border-radius: 16px;
  padding: 40px 40px 24px;
  box-shadow: 0 24px 64px rgba(0, 0, 0, 0.4);
}

.title {
  font-size: 24px;
  font-weight: 700;
  color: #1a3a6b;
  text-align: center;
  margin: 0 0 28px;
}

.login-btn {
  width: 100%;
  height: 44px;
  font-size: 16px;
  letter-spacing: 2px;
  border-radius: 6px;
}
</style>
