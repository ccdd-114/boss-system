<template>
  <div class="login-wrap">
    <div class="login-glow login-glow--1" />
    <div class="login-glow login-glow--2" />
    <div class="login-card">
      <div class="login-brand">
        <div class="login-logo">
          <el-icon :size="28"><DataAnalysis /></el-icon>
        </div>
        <div>
          <div class="login-title">总经理经营调度台</div>
          <div class="login-sub">销售 · 技术 · 工程 三系统经营驾驶舱</div>
        </div>
      </div>
      <el-form class="login-form" @submit.prevent="submit">
        <el-form-item>
          <el-input
            v-model="form.username"
            size="large"
            placeholder="账号"
            :prefix-icon="User"
            autocomplete="username"
            @keyup.enter="submit"
          />
        </el-form-item>
        <el-form-item>
          <el-input
            v-model="form.password"
            size="large"
            type="password"
            placeholder="密码"
            :prefix-icon="Lock"
            show-password
            autocomplete="current-password"
            @keyup.enter="submit"
          />
        </el-form-item>
        <el-button class="login-btn" type="primary" size="large" :loading="loading" @click="submit">
          登 录
        </el-button>
      </el-form>
      <div class="login-footer">仅限授权人员访问，数据来自 CRM / 技术支持 / EPC 系统</div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { User, Lock } from '@element-plus/icons-vue'
import { useAuthStore } from '@/store/auth'

const router = useRouter()
const route = useRoute()
const auth = useAuthStore()
const loading = ref(false)
const form = reactive({ username: '', password: '' })

async function submit() {
  if (!form.username.trim() || !form.password) {
    ElMessage.warning('请输入账号和密码')
    return
  }
  loading.value = true
  try {
    await auth.login(form.username.trim(), form.password)
    ElMessage.success('登录成功')
    const redirect = typeof route.query.redirect === 'string' ? route.query.redirect : '/overview'
    router.replace(redirect.startsWith('/') ? redirect : '/overview')
  } catch (e: any) {
    ElMessage.error(e?.message || '登录失败')
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.login-wrap {
  position: relative;
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  background: linear-gradient(135deg, #0f172a 0%, #1e3a8a 55%, #3b5bdb 100%);
  overflow: hidden;
  padding: 20px;
}
.login-glow {
  position: absolute;
  border-radius: 50%;
  filter: blur(80px);
  opacity: 0.45;
}
.login-glow--1 {
  width: 420px;
  height: 420px;
  background: #6366f1;
  top: -120px;
  right: -80px;
}
.login-glow--2 {
  width: 360px;
  height: 360px;
  background: #22d3ee;
  bottom: -120px;
  left: -60px;
}
.login-card {
  position: relative;
  z-index: 1;
  width: 100%;
  max-width: 420px;
  background: rgba(255, 255, 255, 0.97);
  border-radius: 20px;
  padding: 34px 32px 26px;
  box-shadow: 0 24px 60px rgba(15, 23, 42, 0.35);
}
.login-brand {
  display: flex;
  align-items: center;
  gap: 14px;
  margin-bottom: 26px;
}
.login-logo {
  width: 52px;
  height: 52px;
  border-radius: 14px;
  background: linear-gradient(135deg, #3b5bdb, #6366f1);
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  flex: none;
  box-shadow: 0 8px 18px rgba(59, 91, 219, 0.35);
}
.login-title {
  font-size: 20px;
  font-weight: 800;
  color: #111827;
  letter-spacing: 0.5px;
}
.login-sub {
  font-size: 12px;
  color: #6b7280;
  margin-top: 4px;
}
.login-btn {
  width: 100%;
  margin-top: 6px;
  height: 44px;
  font-size: 15px;
  font-weight: 600;
  letter-spacing: 2px;
}
.login-footer {
  margin-top: 18px;
  text-align: center;
  font-size: 12px;
  color: #9ca3af;
}
</style>
