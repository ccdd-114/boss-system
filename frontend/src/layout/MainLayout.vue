<template>
  <div class="layout" :class="{ 'layout--collapsed': collapsed }">
    <aside class="sidebar">
      <div class="sidebar__brand">
        <div class="sidebar__logo">
          <el-icon :size="20"><DataAnalysis /></el-icon>
        </div>
        <div v-show="!collapsed" class="sidebar__brand-text">
          <div class="sidebar__name">经营调度台</div>
          <div class="sidebar__sub">BOSS CONSOLE</div>
        </div>
      </div>
      <el-scrollbar class="sidebar__scroll">
        <div v-for="group in menuGroups" :key="group.title" class="menu-group">
          <div v-show="!collapsed" class="menu-group__title">{{ group.title }}</div>
          <div
            v-for="item in group.items"
            :key="item.path"
            class="menu-item"
            :class="{ 'menu-item--active': route.path === item.path }"
            @click="go(item.path)"
          >
            <el-icon :size="17" class="menu-item__icon"><component :is="item.icon" /></el-icon>
            <span v-show="!collapsed" class="menu-item__label">{{ item.label }}</span>
            <span v-if="!collapsed && badgeOf(item.path)" class="menu-item__badge">{{ badgeOf(item.path) }}</span>
          </div>
        </div>
      </el-scrollbar>
      <div class="sidebar__foot" @click="collapsed = !collapsed">
        <el-icon><component :is="collapsed ? 'Expand' : 'Fold'" /></el-icon>
        <span v-show="!collapsed">收起菜单</span>
      </div>
    </aside>

    <div class="main">
      <header class="topbar">
        <div class="topbar__left">
          <el-button class="mobile-menu-btn" text circle @click="drawerVisible = true">
            <el-icon :size="20"><Menu /></el-icon>
          </el-button>
          <div class="topbar__title">{{ route.meta.title || '' }}</div>
        </div>
        <div class="topbar__right">
          <el-tooltip content="手动同步三系统数据" placement="bottom">
            <el-button text circle :loading="syncing" @click="runSync">
              <el-icon :size="18"><Refresh /></el-icon>
            </el-button>
          </el-tooltip>
          <el-dropdown trigger="click" @command="onUserCommand">
            <div class="topbar__user">
              <div class="avatar">{{ (auth.user?.nickname || auth.user?.username || '?').slice(0, 1) }}</div>
              <div class="topbar__user-text">
                <div class="topbar__user-name">{{ auth.user?.nickname || auth.user?.username }}</div>
                <div class="topbar__user-role">{{ auth.roleLabel }}</div>
              </div>
              <el-icon class="topbar__user-caret"><ArrowDown /></el-icon>
            </div>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="password" :icon="Key">修改密码</el-dropdown-item>
                <el-dropdown-item command="logout" :icon="SwitchButton" divided>退出登录</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </header>
      <el-scrollbar class="content">
        <router-view />
      </el-scrollbar>
    </div>

    <el-drawer v-model="drawerVisible" direction="ltr" size="250px" :with-header="false" class="mobile-drawer">
      <div class="mobile-sidebar">
        <div class="sidebar__brand" style="padding: 18px 16px">
          <div class="sidebar__logo">
            <el-icon :size="20"><DataAnalysis /></el-icon>
          </div>
          <div class="sidebar__brand-text">
            <div class="sidebar__name">经营调度台</div>
            <div class="sidebar__sub">BOSS CONSOLE</div>
          </div>
        </div>
        <div v-for="group in menuGroups" :key="group.title" class="menu-group">
          <div class="menu-group__title">{{ group.title }}</div>
          <div
            v-for="item in group.items"
            :key="item.path"
            class="menu-item"
            :class="{ 'menu-item--active': route.path === item.path }"
            @click="go(item.path)"
          >
            <el-icon :size="17" class="menu-item__icon"><component :is="item.icon" /></el-icon>
            <span class="menu-item__label">{{ item.label }}</span>
            <span v-if="badgeOf(item.path)" class="menu-item__badge">{{ badgeOf(item.path) }}</span>
          </div>
        </div>
      </div>
    </el-drawer>

    <el-dialog
      v-model="pwdVisible"
      title="修改密码"
      width="430px"
      append-to-body
      :close-on-click-modal="false"
      @closed="resetPwdForm"
    >
      <el-form ref="pwdFormRef" :model="pwdForm" :rules="pwdRules" label-position="top" @submit.prevent="submitPwd">
        <el-form-item label="原密码" prop="oldPassword">
          <el-input
            v-model="pwdForm.oldPassword"
            type="password"
            show-password
            placeholder="请输入当前密码"
            autocomplete="current-password"
          />
        </el-form-item>
        <el-form-item label="新密码" prop="newPassword">
          <el-input
            v-model="pwdForm.newPassword"
            type="password"
            show-password
            placeholder="8~64 位，包含字母和数字"
            autocomplete="new-password"
          />
        </el-form-item>
        <el-form-item label="确认新密码" prop="confirmPassword">
          <el-input
            v-model="pwdForm.confirmPassword"
            type="password"
            show-password
            placeholder="请再次输入新密码"
            autocomplete="new-password"
            @keyup.enter="submitPwd"
          />
        </el-form-item>
      </el-form>
      <div class="pwd-tip">修改成功后，其他设备上的登录会失效。</div>
      <template #footer>
        <el-button @click="pwdVisible = false">取消</el-button>
        <el-button type="primary" :loading="pwdSubmitting" @click="submitPwd">确认修改</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox, type FormInstance, type FormRules } from 'element-plus'
import { Key, SwitchButton } from '@element-plus/icons-vue'
import { useAuthStore } from '@/store/auth'
import { get, post } from '@/api/http'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const collapsed = ref(false)
const drawerVisible = ref(false)
const syncing = ref(false)
const badges = ref<Record<string, number>>({})

const pwdVisible = ref(false)
const pwdSubmitting = ref(false)
const pwdFormRef = ref<FormInstance>()
const pwdForm = reactive({ oldPassword: '', newPassword: '', confirmPassword: '' })

const pwdRules: FormRules = {
  oldPassword: [{ required: true, message: '请输入原密码', trigger: 'blur' }],
  newPassword: [
    {
      validator: (_rule, value, callback) => {
        if (!value) return callback(new Error('请输入新密码'))
        if (value.length < 8 || value.length > 64) return callback(new Error('新密码长度需为 8~64 位'))
        if (!/[A-Za-z]/.test(value) || !/\d/.test(value)) return callback(new Error('新密码需同时包含字母和数字'))
        if (value === pwdForm.oldPassword) return callback(new Error('新密码不能与原密码相同'))
        callback()
      },
      trigger: 'blur',
    },
  ],
  confirmPassword: [
    {
      validator: (_rule, value, callback) => {
        if (!value) return callback(new Error('请再次输入新密码'))
        if (value !== pwdForm.newPassword) return callback(new Error('两次输入的新密码不一致'))
        callback()
      },
      trigger: 'blur',
    },
  ],
}

const menuGroups = [
  {
    title: '工作台',
    items: [
      { path: '/overview', label: '经营总览', icon: 'Odometer' },
      { path: '/boards', label: '系统看板', icon: 'DataBoard' },
      { path: '/axis', label: '业务全轴', icon: 'Share' },
    ],
  },
  {
    title: '协同',
    items: [
      { path: '/approvals', label: '审批中心', icon: 'Stamp' },
      { path: '/announcements', label: '公告中心', icon: 'Bell' },
      { path: '/feedback', label: '留言反馈', icon: 'ChatDotRound' },
      { path: '/dispatches', label: '督办台账', icon: 'List' },
    ],
  },
  {
    title: '智能',
    items: [{ path: '/xiaoche', label: '小澈', icon: 'MagicStick' }],
  },
  {
    title: '管理',
    items: [{ path: '/settings', label: '系统设置', icon: 'Setting' }],
  },
]

function go(path: string) {
  drawerVisible.value = false
  router.push(path)
}

function badgeOf(path: string) {
  const n = badges.value[path] || 0
  if (!n) return ''
  return n > 99 ? '99+' : String(n)
}

async function loadBadges() {
  try {
    const [approvals, feedback] = await Promise.all([
      get<{ count: number }>('/approvals/pending-count').catch(() => ({ count: 0 })),
      get<{ unreadCount: number }>('/feedback/threads', { unread: 1, page: 0, size: 1 }).catch(() => ({ unreadCount: 0 })),
    ])
    badges.value = {
      '/approvals': Number(approvals?.count || 0),
      '/feedback': Number(feedback?.unreadCount || 0),
    }
  } catch {
    // 忽略角标错误
  }
}

async function runSync() {
  syncing.value = true
  try {
    await post('/sync/run')
    ElMessage.success('已触发同步，数据稍后刷新')
    setTimeout(loadBadges, 1500)
    if (route.path === '/overview') {
      window.dispatchEvent(new CustomEvent('boss-refresh'))
    }
  } catch (e: any) {
    ElMessage.error(e?.message || '同步失败')
  } finally {
    syncing.value = false
  }
}

function onUserCommand(command: string) {
  if (command === 'password') {
    pwdVisible.value = true
  } else if (command === 'logout') {
    logout()
  }
}

function resetPwdForm() {
  pwdForm.oldPassword = ''
  pwdForm.newPassword = ''
  pwdForm.confirmPassword = ''
  pwdFormRef.value?.clearValidate()
}

async function submitPwd() {
  if (!pwdFormRef.value) return
  try {
    await pwdFormRef.value.validate()
  } catch {
    return
  }
  pwdSubmitting.value = true
  try {
    await post('/auth/change-password', {
      oldPassword: pwdForm.oldPassword,
      newPassword: pwdForm.newPassword,
    })
    ElMessage.success('密码已修改，其他设备需重新登录')
    pwdVisible.value = false
  } catch (e: any) {
    ElMessage.error(e?.message || '修改密码失败')
  } finally {
    pwdSubmitting.value = false
  }
}

async function logout() {
  try {
    await ElMessageBox.confirm('确定退出登录？', '退出', { type: 'warning' })
  } catch {
    return
  }
  await auth.logout()
  router.replace('/login')
}

let timer: any = null
onMounted(() => {
  auth.refreshMe()
  loadBadges()
  timer = setInterval(loadBadges, 60000)
})
onBeforeUnmount(() => clearInterval(timer))
watch(() => route.path, loadBadges)
</script>

<style scoped>
.layout {
  display: flex;
  height: 100vh;
  overflow: hidden;
  background: var(--boss-bg);
}
.sidebar {
  width: 224px;
  flex: none;
  background: #ffffff;
  color: var(--boss-text-2);
  display: flex;
  flex-direction: column;
  transition: width 0.2s ease;
  border-right: 1px solid var(--boss-border);
  z-index: 20;
}
.layout--collapsed .sidebar {
  width: 72px;
}
.sidebar__brand {
  display: flex;
  align-items: center;
  gap: 11px;
  padding: 20px 18px;
  min-height: 68px;
}
.sidebar__logo {
  width: 36px;
  height: 36px;
  border-radius: 11px;
  flex: none;
  background: #1e293b;
  color: #ffffff;
  display: flex;
  align-items: center;
  justify-content: center;
  box-shadow: 0 4px 10px rgba(15, 23, 42, 0.16);
}
.sidebar__name {
  font-size: 15px;
  font-weight: 700;
  color: #0f172a;
  white-space: nowrap;
  letter-spacing: 0.2px;
}
.sidebar__sub {
  font-size: 10px;
  letter-spacing: 1.4px;
  color: #98a2b3;
  margin-top: 2px;
}
.sidebar__scroll {
  flex: 1;
  padding: 6px 0;
}
.menu-group {
  padding: 7px 0;
}
.menu-group__title {
  padding: 6px 20px 5px;
  font-size: 11px;
  color: #98a2b3;
  letter-spacing: 0.8px;
}
.menu-item {
  display: flex;
  align-items: center;
  gap: 10px;
  margin: 2px 10px;
  padding: 9px 12px;
  border-radius: 10px;
  cursor: pointer;
  color: #526075;
  transition: background 0.15s, color 0.15s;
  white-space: nowrap;
  position: relative;
}
.menu-item:hover {
  background: #f4f6fa;
  color: #0f172a;
}
.menu-item--active {
  background: var(--boss-primary-soft);
  color: var(--boss-primary);
  font-weight: 600;
}
.menu-item__icon {
  flex: none;
}
.menu-item__label {
  flex: 1;
  font-size: 14px;
}
.menu-item__badge {
  background: #ef4444;
  color: #fff;
  font-size: 11px;
  line-height: 17px;
  padding: 0 6px;
  border-radius: 9px;
  font-weight: 600;
}
.sidebar__foot {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  padding: 13px 12px;
  border-top: 1px solid var(--boss-border);
  font-size: 12px;
  color: #98a2b3;
  cursor: pointer;
}
.sidebar__foot:hover {
  color: #0f172a;
}
.main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}
.topbar {
  height: 64px;
  flex: none;
  background: rgba(255, 255, 255, 0.9);
  backdrop-filter: blur(8px);
  border-bottom: 1px solid var(--boss-border);
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 28px;
  z-index: 10;
}
.topbar__left {
  display: flex;
  align-items: center;
  gap: 8px;
}
.topbar__title {
  font-size: 15px;
  font-weight: 600;
  color: #344054;
}
.topbar__right {
  display: flex;
  align-items: center;
  gap: 8px;
}
.topbar__user {
  display: flex;
  align-items: center;
  gap: 9px;
  padding: 4px 10px 4px 5px;
  border-radius: 22px;
  background: #f8f9fc;
  border: 1px solid var(--boss-border);
  cursor: pointer;
  outline: none;
  transition: border-color 0.15s, background 0.15s;
}
.topbar__user:hover {
  background: #f2f4f9;
  border-color: #d9e0eb;
}
.avatar {
  width: 30px;
  height: 30px;
  border-radius: 50%;
  background: linear-gradient(135deg, #3b5bd9, #6478e8);
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  font-weight: 600;
  font-size: 13px;
}
.topbar__user-name {
  font-size: 13px;
  font-weight: 600;
  line-height: 1.25;
  color: #1d2939;
}
.topbar__user-role {
  font-size: 11px;
  color: var(--boss-muted);
  line-height: 1.2;
}
.topbar__user-caret {
  color: #98a2b3;
  font-size: 12px;
}
.content {
  flex: 1;
  overflow: hidden;
}
.content :deep(.el-scrollbar__view) {
  min-height: 100%;
}
.mobile-menu-btn {
  display: none;
}
.mobile-sidebar {
  background: #ffffff;
  min-height: 100vh;
  margin: -20px;
  color: var(--boss-text-2);
}
.pwd-tip {
  font-size: 12px;
  color: var(--boss-muted);
  background: #f7f8fc;
  border-radius: 9px;
  padding: 9px 12px;
  line-height: 1.5;
}
@media (max-width: 900px) {
  .sidebar {
    display: none;
  }
  .mobile-menu-btn {
    display: inline-flex;
  }
  .topbar__user-text {
    display: none;
  }
  .topbar__user {
    padding: 3px;
    border: none;
    background: transparent;
  }
  .topbar__user-caret {
    display: none;
  }
  .topbar {
    padding: 0 12px;
  }
}
</style>
