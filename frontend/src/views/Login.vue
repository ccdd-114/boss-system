<template>
  <div class="login-wrap">
    <div class="login-panel">
      <div class="login-brand-panel">
        <div class="login-brand">
          <div class="login-logo">
            <el-icon :size="24"><DataAnalysis /></el-icon>
          </div>
          <div class="login-brand-name">经营调度台</div>
        </div>
        <div class="login-hero">
          <h1>总经理经营调度台</h1>
          <p>销售、技术、工程三系统数据，汇成一张清晰的经营视图。</p>
        </div>
        <div class="login-systems">
          <span><i style="background: #3b82f6" />销售 CRM</span>
          <span><i style="background: #8b5cf6" />技术支持</span>
          <span><i style="background: #10b981" />工程管理</span>
        </div>
      </div>

      <div class="login-form-panel">
        <div class="login-form-title">欢迎回来</div>
        <div class="login-form-sub">请登录您的账号</div>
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
        <div class="login-footer">仅限授权人员访问</div>
      </div>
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
  min-height: 100vh;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 24px;
  background:
    radial-gradient(700px 420px at 12% 8%, #e8edff 0%, transparent 60%),
    radial-gradient(600px 380px at 92% 92%, #e6f4f1 0%, transparent 60%),
    #f4f6fa;
}
.login-panel {
  width: 100%;
  max-width: 900px;
  min-height: 520px;
  display: grid;
  grid-template-columns: 1.05fr 0.95fr;
  background: #ffffff;
  border-radius: 24px;
  overflow: hidden;
  border: 1px solid var(--boss-border);
  box-shadow: 0 30px 70px rgba(15, 23, 42, 0.12);
}
.login-brand-panel {
  background: linear-gradient(160deg, #101a38 0%, #172a5c 58%, #203c86 100%);
  color: #fff;
  padding: 42px 40px;
  display: flex;
  flex-direction: column;
}
.login-brand {
  display: flex;
  align-items: center;
  gap: 11px;
}
.login-logo {
  width: 42px;
  height: 42px;
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.14);
  border: 1px solid rgba(255, 255, 255, 0.16);
  display: flex;
  align-items: center;
  justify-content: center;
}
.login-brand-name {
  font-size: 16px;
  font-weight: 600;
  letter-spacing: 0.4px;
}
.login-hero {
  margin-top: auto;
  margin-bottom: 34px;
}
.login-hero h1 {
  margin: 0 0 12px;
  font-size: 30px;
  line-height: 1.3;
  font-weight: 700;
  letter-spacing: -0.4px;
}
.login-hero p {
  margin: 0;
  max-width: 320px;
  font-size: 13.5px;
  line-height: 1.7;
  color: rgba(255, 255, 255, 0.66);
}
.login-systems {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.login-systems span {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  padding: 6px 11px;
  border-radius: 999px;
  font-size: 12px;
  color: rgba(255, 255, 255, 0.82);
  background: rgba(255, 255, 255, 0.08);
  border: 1px solid rgba(255, 255, 255, 0.1);
}
.login-systems i {
  width: 6px;
  height: 6px;
  border-radius: 50%;
}
.login-form-panel {
  padding: 54px 48px 40px;
  display: flex;
  flex-direction: column;
}
.login-form-title {
  font-size: 22px;
  font-weight: 700;
  color: #101828;
}
.login-form-sub {
  font-size: 13px;
  color: var(--boss-muted);
  margin: 6px 0 28px;
}
.login-form :deep(.el-form-item) {
  margin-bottom: 18px;
}
.login-form :deep(.el-input__wrapper) {
  padding: 2px 14px;
  border-radius: 12px;
  background: #f8f9fc;
  box-shadow: 0 0 0 1px #e7ebf2 inset;
}
.login-form :deep(.el-input__wrapper.is-focus) {
  background: #fff;
  box-shadow: 0 0 0 1px var(--boss-primary) inset, 0 0 0 3px rgba(49, 85, 217, 0.1);
}
.login-form :deep(.el-input__inner) {
  height: 42px;
}
.login-btn {
  width: 100%;
  height: 46px;
  margin-top: 4px;
  font-size: 15px;
  font-weight: 600;
  letter-spacing: 2px;
  border-radius: 12px;
}
.login-footer {
  margin-top: auto;
  padding-top: 28px;
  font-size: 12px;
  color: #a3adbd;
  text-align: center;
}
@media (max-width: 760px) {
  .login-wrap {
    padding: 14px;
  }
  .login-panel {
    max-width: 440px;
    min-height: 0;
    grid-template-columns: 1fr;
    border-radius: 20px;
  }
  .login-brand-panel {
    padding: 24px 24px 22px;
  }
  .login-hero {
    margin: 24px 0 18px;
  }
  .login-hero h1 {
    font-size: 22px;
  }
  .login-hero p {
    display: none;
  }
  .login-form-panel {
    padding: 28px 24px 24px;
  }
}
</style>
