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
          <div class="topbar__user">
            <div class="avatar">{{ (auth.user?.nickname || auth.user?.username || '?').slice(0, 1) }}</div>
            <div class="topbar__user-text">
              <div class="topbar__user-name">{{ auth.user?.nickname || auth.user?.username }}</div>
              <div class="topbar__user-role">{{ auth.roleLabel }}</div>
            </div>
          </div>
          <el-button text @click="logout">退出</el-button>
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
  </div>
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useAuthStore } from '@/store/auth'
import { get, post } from '@/api/http'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const collapsed = ref(false)
const drawerVisible = ref(false)
const syncing = ref(false)
const badges = ref<Record<string, number>>({})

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
}
.sidebar {
  width: 220px;
  flex: none;
  background: linear-gradient(180deg, #141e3c 0%, #1b2a55 60%, #1e3a8a 100%);
  color: #cbd5e1;
  display: flex;
  flex-direction: column;
  transition: width 0.2s ease;
  z-index: 20;
}
.layout--collapsed .sidebar {
  width: 68px;
}
.sidebar__brand {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 18px 16px;
  border-bottom: 1px solid rgba(255, 255, 255, 0.08);
  min-height: 66px;
}
.sidebar__logo {
  width: 36px;
  height: 36px;
  border-radius: 10px;
  flex: none;
  background: linear-gradient(135deg, #4f6ef7, #818cf8);
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  box-shadow: 0 4px 12px rgba(79, 110, 247, 0.4);
}
.sidebar__name {
  font-size: 15px;
  font-weight: 800;
  color: #fff;
  white-space: nowrap;
}
.sidebar__sub {
  font-size: 10px;
  letter-spacing: 1.5px;
  color: #94a3b8;
  margin-top: 2px;
}
.sidebar__scroll {
  flex: 1;
  padding: 8px 0;
}
.menu-group {
  padding: 6px 0;
}
.menu-group__title {
  padding: 8px 20px 4px;
  font-size: 11px;
  color: #7c8db5;
  letter-spacing: 1px;
}
.menu-item {
  display: flex;
  align-items: center;
  gap: 10px;
  margin: 2px 10px;
  padding: 9px 12px;
  border-radius: 9px;
  cursor: pointer;
  color: #cbd5e1;
  transition: all 0.15s;
  white-space: nowrap;
  position: relative;
}
.menu-item:hover {
  background: rgba(255, 255, 255, 0.08);
  color: #fff;
}
.menu-item--active {
  background: linear-gradient(90deg, rgba(79, 110, 247, 0.95), rgba(99, 102, 241, 0.75));
  color: #fff;
  box-shadow: 0 4px 12px rgba(59, 91, 219, 0.35);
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
  line-height: 16px;
  padding: 0 6px;
  border-radius: 9px;
  font-weight: 600;
}
.sidebar__foot {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  padding: 12px;
  border-top: 1px solid rgba(255, 255, 255, 0.08);
  font-size: 12px;
  color: #94a3b8;
  cursor: pointer;
}
.sidebar__foot:hover {
  color: #fff;
}
.main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
}
.topbar {
  height: 60px;
  flex: none;
  background: #fff;
  border-bottom: 1px solid var(--boss-border);
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 0 20px;
  box-shadow: 0 1px 4px rgba(15, 23, 42, 0.04);
  z-index: 10;
}
.topbar__left {
  display: flex;
  align-items: center;
  gap: 8px;
}
.topbar__title {
  font-size: 16px;
  font-weight: 700;
  color: #111827;
}
.topbar__right {
  display: flex;
  align-items: center;
  gap: 10px;
}
.topbar__user {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 4px 10px 4px 4px;
  border-radius: 20px;
  background: #f8fafc;
  border: 1px solid var(--boss-border);
}
.avatar {
  width: 30px;
  height: 30px;
  border-radius: 50%;
  background: linear-gradient(135deg, #3b5bdb, #6366f1);
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  font-weight: 700;
  font-size: 13px;
}
.topbar__user-name {
  font-size: 13px;
  font-weight: 600;
  line-height: 1.2;
}
.topbar__user-role {
  font-size: 11px;
  color: var(--boss-muted);
  line-height: 1.2;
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
  background: linear-gradient(180deg, #141e3c 0%, #1b2a55 60%, #1e3a8a 100%);
  min-height: 100vh;
  margin: -20px;
  color: #cbd5e1;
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
  .topbar {
    padding: 0 12px;
  }
}
</style>
