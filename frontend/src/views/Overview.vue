<template>
  <div class="page overview">
    <header class="hero">
      <div>
        <div class="hero__eyebrow">{{ todayText }}</div>
        <h1 class="hero__title">{{ greeting }}，{{ displayName }}</h1>
      </div>
      <div class="hero__actions">
        <div class="sync-chip" :class="{ 'sync-chip--warn': syncProblem }">
          <span class="sync-chip__dot" />
          <span>{{ syncText }}</span>
        </div>
        <el-button class="refresh-btn" :icon="Refresh" :loading="loading" @click="load">刷新</el-button>
      </div>
    </header>

    <div v-loading="loading && !data" class="overview-body">
      <template v-if="data">
        <!-- 核心指标 -->
        <section class="metric-grid">
          <div
            v-for="kpi in primaryKpis"
            :key="kpi.key"
            class="metric-card"
            :class="{
              'metric-card--clickable': kpi.drill,
              'metric-card--attention': kpi.key === 'pending_decision_count' && Number(kpi.value) > 0,
            }"
            :style="{ '--accent': kpiAccent(kpi) }"
            @click="drillKpi(kpi)"
          >
            <div class="metric-card__top">
              <div class="metric-card__label">
                {{ kpi.label }}
                <span v-if="kpi.systemCode" class="metric-card__src">{{ systemLabel(kpi.systemCode) }}</span>
              </div>
              <div class="metric-card__icon">
                <el-icon :size="18"><component :is="kpiIcon(kpi.key)" /></el-icon>
              </div>
            </div>
            <div class="metric-card__value">{{ kpiValue(kpi) }}</div>
            <div class="metric-card__sub">{{ kpiSub(kpi) }}</div>
          </div>
        </section>

        <div class="dashboard-grid">
          <!-- 待我处理 -->
          <section class="card action-card">
            <div class="card-head">
              <div>
                <h3>待我处理</h3>
                <p class="card-sub">需要您决策或回复的事项</p>
              </div>
              <el-button text type="primary" @click="router.push('/approvals')">
                全部审批 <el-icon class="link-arrow"><ArrowRight /></el-icon>
              </el-button>
            </div>
            <div v-if="!actionItems.length" class="empty-state">
              <el-icon :size="26" color="#12b76a"><CircleCheckFilled /></el-icon>
              <span>当前没有待处理事项</span>
            </div>
            <div v-else class="action-list">
              <div v-for="item in actionItems" :key="item.key" class="action-item" @click="router.push(item.path)">
                <span class="action-tag" :class="'action-tag--' + item.kind">{{ item.kindLabel }}</span>
                <div class="action-main">
                  <div class="action-title">{{ item.title }}</div>
                  <div class="action-meta">{{ item.meta }}</div>
                </div>
                <el-icon class="row-arrow"><ArrowRight /></el-icon>
              </div>
            </div>
          </section>

          <!-- 三系统状态 -->
          <section class="card systems-card">
            <div class="card-head">
              <h3>三系统状态</h3>
              <el-button text type="primary" @click="router.push('/boards')">
                系统看板 <el-icon class="link-arrow"><ArrowRight /></el-icon>
              </el-button>
            </div>
            <div class="system-list">
              <div v-for="sys in enabledSystems" :key="sys.systemCode" class="system-row" @click="goBoard(sys.systemCode)">
                <span class="system-dot" :style="{ background: sys.color || systemColor(sys.systemCode) }" />
                <span class="system-name">{{ sys.systemName || systemName(sys.systemCode) }}</span>
                <span class="system-status" :class="{ 'system-status--down': !isHealthy(sys) }">{{ healthText(sys) }}</span>
                <el-icon class="row-arrow"><ArrowRight /></el-icon>
              </div>
              <div v-if="!enabledSystems.length" class="empty-inline">暂无接入系统</div>
            </div>
            <div class="quick-stats">
              <button class="quick-stat" @click="router.push('/feedback')">
                <span class="quick-stat__num" :class="{ alert: (data.feedbackUnread || 0) > 0 }">{{ data.feedbackUnread ?? 0 }}</span>
                <span class="quick-stat__label">未读留言</span>
              </button>
              <button class="quick-stat" @click="router.push('/dispatches')">
                <span class="quick-stat__num">{{ data.dispatchOpen ?? 0 }}</span>
                <span class="quick-stat__label">进行中督办</span>
              </button>
            </div>
          </section>

          <!-- 重点关注 -->
          <section class="card risk-card">
            <div class="card-head">
              <div class="card-head__title">
                <h3>重点关注</h3>
                <span v-if="(data.riskTotal || 0) > 0" class="count-chip">{{ data.riskTotal }}</span>
              </div>
              <el-button text type="primary" @click="router.push('/axis')">
                全部风险 <el-icon class="link-arrow"><ArrowRight /></el-icon>
              </el-button>
            </div>
            <div v-if="!riskList.length" class="empty-state">
              <el-icon :size="26" color="#12b76a"><CircleCheckFilled /></el-icon>
              <span>暂无风险预警，经营状态良好</span>
            </div>
            <div v-else class="risk-list">
              <div v-for="(r, i) in riskList" :key="i" class="risk-row" @click="router.push('/axis')">
                <span class="risk-dot" :style="{ background: severityColor(r.level) }" />
                <div class="risk-main">
                  <div class="risk-title">{{ r.title }}</div>
                  <div class="risk-meta">
                    {{ systemName(r.sourceSystem) }}
                    <template v-if="r.owner"> · {{ r.owner }}</template>
                    <template v-if="r.since"> · {{ fmtTime(r.since) }}</template>
                  </div>
                </div>
                <span class="risk-level" :class="'risk-level--' + String(r.level || 'LOW').toLowerCase()">
                  {{ severityLabel(r.level) }}
                </span>
              </div>
            </div>
          </section>

          <!-- 最新公告 -->
          <section class="card notice-card">
            <div class="card-head">
              <h3>最新公告</h3>
              <el-button text type="primary" @click="router.push('/announcements')">
                公告中心 <el-icon class="link-arrow"><ArrowRight /></el-icon>
              </el-button>
            </div>
            <div v-if="!noticeList.length" class="empty-state">
              <span>暂无公告</span>
            </div>
            <div v-else class="notice-list">
              <div v-for="ann in noticeList" :key="ann.id" class="notice-row" @click="router.push('/announcements')">
                <span class="notice-title">{{ ann.title }}</span>
                <span class="notice-date">{{ fmtDate(ann.publishedAt || ann.createdAt) }}</span>
              </div>
            </div>
          </section>
        </div>
      </template>
      <div v-else-if="!loading" class="load-empty">
        <el-empty description="暂无数据">
          <el-button type="primary" @click="load">重新加载</el-button>
        </el-empty>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  Refresh,
  ArrowRight,
  CircleCheckFilled,
  Money,
  Wallet,
  FolderOpened,
  Stamp,
} from '@element-plus/icons-vue'
import { get } from '@/api/http'
import { useAuthStore } from '@/store/auth'
import {
  fmtAmount,
  fmtTime,
  fmtDate,
  systemColor,
  systemName,
  severityColor,
  severityLabel,
} from '@/utils/format'

interface ActionItem {
  key: string
  kind: 'approval' | 'feedback'
  kindLabel: string
  title: string
  meta: string
  path: string
}

const router = useRouter()
const auth = useAuthStore()
const loading = ref(false)
const data = ref<any>(null)

const displayName = computed(() => auth.user?.nickname || auth.user?.username || '总经理')
const greeting = computed(() => {
  const hour = new Date().getHours()
  if (hour < 6) return '夜深了'
  if (hour < 12) return '上午好'
  if (hour < 18) return '下午好'
  return '晚上好'
})
const todayText = computed(() =>
  new Intl.DateTimeFormat('zh-CN', { month: 'long', day: 'numeric', weekday: 'long' }).format(new Date()),
)

const PRIMARY_KEYS = ['month_signed_amount', 'month_received_amount', 'active_project_count', 'pending_decision_count']
const KPI_ICONS: Record<string, any> = {
  month_signed_amount: Money,
  month_received_amount: Wallet,
  active_project_count: FolderOpened,
  pending_decision_count: Stamp,
}
const KPI_ACCENTS: Record<string, string> = {
  month_signed_amount: '#3155d9',
  month_received_amount: '#0e9384',
  active_project_count: '#7a5af8',
  pending_decision_count: '#d97706',
}

const primaryKpis = computed(() => {
  const all = data.value?.kpis || []
  const byKey = new Map<string, any>(all.map((k: any) => [k.key, k]))
  return PRIMARY_KEYS.map((key) => byKey.get(key)).filter(Boolean)
})

const enabledSystems = computed(() => {
  const list = data.value?.systems || []
  const picked = list.filter((s: any) => ['CRM', 'TECH', 'EPC'].includes(String(s.systemCode || '').toUpperCase()))
  return picked
})

const riskList = computed(() => (data.value?.risks || []).slice(0, 4))
const noticeList = computed(() => (data.value?.announcements || []).slice(0, 4))

const unreadFeedback = computed(() => {
  const items = data.value?.feedbackUnreadItems
  if (Array.isArray(items)) return items
  return Array.isArray(data.value?.feedbackThreads) ? data.value.feedbackThreads : []
})

const actionItems = computed<ActionItem[]>(() => {
  const items: ActionItem[] = []
  const approvals = data.value?.pendingApprovals || []
  for (const a of approvals.slice(0, 3)) {
    if (items.length >= 4) break
    items.push({
      key: a.key || `approval-${items.length}`,
      kind: 'approval',
      kindLabel: approvalKindLabel(a.type),
      title: cleanTitle(a.title || a.summary || '待审批事项'),
      meta: [a.applicantName, fmtTime(a.createdAt)].filter(Boolean).join(' · ') || '待处理',
      path: '/approvals',
    })
  }
  for (const f of unreadFeedback.value) {
    if (items.length >= 4) break
    items.push({
      key: `feedback-${f.id}`,
      kind: 'feedback',
      kindLabel: '留言',
      title: f.title || '未读留言',
      meta: [systemName(f.sourceSystem), f.targetName, fmtTime(f.lastMessageAt || f.createdAt)]
        .filter(Boolean)
        .join(' · '),
      path: '/feedback',
    })
  }
  return items
})

const syncProblem = computed(() => {
  const s = data.value?.sync
  if (!s || !s.lastRunResult) return false
  return !['SUCCESS', 'OK'].includes(String(s.lastRunResult).toUpperCase())
})

const syncText = computed(() => {
  const d = data.value
  const s = d?.sync
  if (!d) return '正在加载'
  if (s?.running) return '正在同步数据…'
  if (s?.lastRunAt) {
    if (syncProblem.value) return `同步异常 · ${fmtTime(s.lastRunAt)}`
    return `数据已同步 · ${fmtTime(s.lastRunAt)}`
  }
  return `数据更新于 ${fmtTime(d.generatedAt)}`
})

async function load() {
  loading.value = true
  try {
    data.value = await get('/overview')
  } catch (e: any) {
    ElMessage.error(e?.message || '加载失败')
  } finally {
    loading.value = false
  }
}

function kpiIcon(key: string) {
  return KPI_ICONS[key] || Stamp
}

function kpiAccent(kpi: any) {
  if (kpi.key === 'pending_decision_count' && Number(kpi.value) > 0) return '#d97706'
  return KPI_ACCENTS[kpi.key] || systemColor(kpi.systemCode)
}

function kpiValue(kpi: any) {
  if (kpi.hasData === false || kpi.value === null || kpi.value === undefined) return '—'
  return kpi.display || fmtAmount(kpi.value)
}

function kpiSub(kpi: any) {
  if (kpi.hasData === false) return '暂无数据'
  if (kpi.target !== undefined && kpi.target !== null) {
    const rate = kpi.targetRate !== undefined && kpi.targetRate !== null ? ` · 达成 ${kpi.targetRate}%` : ''
    return `目标 ${fmtAmount(kpi.target)}${rate}`
  }
  if (kpi.trend !== undefined && kpi.trend !== null) return `趋势 ${kpi.trend}`
  switch (kpi.key) {
    case 'month_signed_amount':
      return '本月累计签约'
    case 'month_received_amount':
      return '本月累计回款'
    case 'active_project_count':
      return 'EPC 在手项目'
    case 'pending_decision_count':
      return Number(kpi.value) > 0 ? '需要您处理' : '暂无待审批事项'
    default:
      return ''
  }
}

function drillKpi(kpi: any) {
  switch (kpi.drill) {
    case 'signed':
    case 'received':
      router.push({ path: '/boards', query: { system: 'CRM' } })
      break
    case 'projects':
      router.push({ path: '/boards', query: { system: 'EPC' } })
      break
    case 'risks':
      router.push({ path: '/axis', query: { tab: 'unlinked' } })
      break
    case 'approvals':
      router.push('/approvals')
      break
    case 'feedback':
      router.push('/feedback')
      break
    default:
      break
  }
}

function goBoard(code: string) {
  router.push({ path: '/boards', query: { system: code } })
}

function systemLabel(code?: string) {
  if (code === 'CRM') return 'CRM'
  if (code === 'TECH') return 'TECH'
  if (code === 'EPC') return 'EPC'
  return code || ''
}

function isHealthy(sys: any) {
  const h = sys.health
  const status = typeof h === 'string' ? h : h?.status || sys.healthStatus
  if (!status) return true
  return ['UP', 'OK', 'HEALTHY'].includes(String(status).toUpperCase())
}

function healthText(sys: any) {
  const h = sys.health
  const status = typeof h === 'string' ? h : h?.status || sys.healthStatus
  if (!status) return '未检测'
  return isHealthy(sys) ? '运行正常' : String(status)
}

function approvalKindLabel(type?: string) {
  if (type === 'ANNOUNCEMENT') return '公告'
  if (type === 'MANAGER_TRAVEL') return '出差'
  return '审批'
}

function cleanTitle(title: string) {
  return String(title || '').replace(/^公告待审批：/, '')
}

function onRefresh() {
  load()
}

let timer: any = null
onMounted(() => {
  load()
  window.addEventListener('boss-refresh', onRefresh)
  timer = setInterval(() => {
    if (document.visibilityState === 'visible') load()
  }, 60000)
})
onBeforeUnmount(() => {
  window.removeEventListener('boss-refresh', onRefresh)
  clearInterval(timer)
})
</script>

<style scoped>
.overview {
  padding-top: 28px;
}
.hero {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
  margin-bottom: 24px;
}
.hero__eyebrow {
  font-size: 13px;
  color: var(--boss-muted);
  margin-bottom: 7px;
}
.hero__title {
  margin: 0;
  font-size: 26px;
  line-height: 1.25;
  font-weight: 700;
  letter-spacing: -0.4px;
  color: #0f172a;
}
.hero__actions {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
}
.sync-chip {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 8px 12px;
  border-radius: 999px;
  background: #ffffff;
  border: 1px solid var(--boss-border);
  color: #667085;
  font-size: 12.5px;
  line-height: 1;
}
.sync-chip__dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #12b76a;
  box-shadow: 0 0 0 3px rgba(18, 183, 106, 0.14);
}
.sync-chip--warn .sync-chip__dot {
  background: #f79009;
  box-shadow: 0 0 0 3px rgba(247, 144, 9, 0.16);
}
.refresh-btn {
  background: #fff;
  border-color: var(--boss-border);
  color: #344054;
}
.overview-body {
  min-height: 320px;
}
.metric-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 16px;
  margin-bottom: 18px;
}
.metric-card {
  --accent: #3155d9;
  position: relative;
  background: #fff;
  border: 1px solid var(--boss-border);
  border-radius: var(--boss-radius);
  box-shadow: var(--boss-shadow);
  padding: 18px 20px 17px;
  overflow: hidden;
  transition: transform 0.16s ease, box-shadow 0.16s ease, border-color 0.16s ease;
}
.metric-card--clickable {
  cursor: pointer;
}
.metric-card--clickable:hover {
  transform: translateY(-2px);
  box-shadow: 0 12px 28px rgba(15, 23, 42, 0.08);
  border-color: #d8e0ee;
}
.metric-card--attention {
  background: linear-gradient(180deg, #fffbf5 0%, #ffffff 100%);
  border-color: #fbe3be;
}
.metric-card__top {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
}
.metric-card__label {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 13px;
  font-weight: 500;
  color: #667085;
  min-height: 34px;
}
.metric-card__src {
  font-size: 10px;
  color: #98a2b3;
  background: #f4f6fa;
  padding: 2px 6px;
  border-radius: 6px;
  letter-spacing: 0.3px;
}
.metric-card__icon {
  width: 36px;
  height: 36px;
  border-radius: 11px;
  background: color-mix(in srgb, var(--accent) 10%, #ffffff);
  color: var(--accent);
  display: flex;
  align-items: center;
  justify-content: center;
  flex: none;
}
.metric-card__value {
  font-size: 32px;
  line-height: 1.15;
  font-weight: 700;
  letter-spacing: -1px;
  color: #101828;
  margin: 12px 0 8px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.metric-card__sub {
  font-size: 12.5px;
  color: #8792a5;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.dashboard-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.45fr) minmax(0, 1fr);
  gap: 18px;
  align-items: start;
}
.dashboard-grid > .card {
  min-height: 260px;
}
.card-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
}
.card-head__title {
  display: flex;
  align-items: center;
  gap: 8px;
}
.card-head h3 {
  margin: 0;
  font-size: 16px;
  font-weight: 700;
  color: #101828;
}
.card-sub {
  margin: 4px 0 0;
  font-size: 12.5px;
  color: #8a95a6;
}
.card-head .el-button {
  padding: 4px 0;
  height: auto;
  font-size: 13px;
}
.link-arrow {
  margin-left: 2px;
  font-size: 12px;
}
.action-list,
.risk-list,
.notice-list {
  display: flex;
  flex-direction: column;
}
.action-item {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 13px 10px;
  margin: 0 -10px;
  border-bottom: 1px solid #f1f4f9;
  border-radius: 10px;
  cursor: pointer;
  transition: background 0.15s;
}
.action-item:last-child,
.risk-row:last-child,
.notice-row:last-child {
  border-bottom: none;
}
.action-item:hover {
  background: #f8f9fc;
}
.action-item:hover .action-title {
  color: var(--boss-primary);
}
.action-tag {
  flex: none;
  min-width: 42px;
  text-align: center;
  padding: 4px 8px;
  border-radius: 7px;
  font-size: 11.5px;
  font-weight: 600;
  line-height: 1.2;
}
.action-tag--approval {
  background: #fff4e5;
  color: #b54708;
}
.action-tag--feedback {
  background: #eef2ff;
  color: #3155d9;
}
.action-main {
  flex: 1;
  min-width: 0;
}
.action-title,
.risk-title,
.notice-title {
  font-size: 14px;
  font-weight: 600;
  color: #1d2939;
  line-height: 1.4;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  transition: color 0.15s;
}
.action-meta,
.risk-meta {
  margin-top: 3px;
  font-size: 12px;
  color: #8a95a6;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.row-arrow {
  flex: none;
  color: #c4ccd8;
  font-size: 13px;
}
.system-list {
  display: flex;
  flex-direction: column;
}
.system-row {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 11px 10px;
  margin: 0 -10px;
  border-radius: 10px;
  cursor: pointer;
  transition: background 0.15s;
}
.system-row:hover {
  background: #f8f9fc;
}
.system-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  flex: none;
}
.system-name {
  flex: 1;
  font-size: 14px;
  font-weight: 600;
  color: #1d2939;
}
.system-status {
  font-size: 12px;
  color: #12a150;
}
.system-status--down {
  color: #d92d20;
}
.empty-inline {
  padding: 14px 0;
  color: #98a2b3;
  font-size: 13px;
}
.quick-stats {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
  margin-top: 14px;
  padding-top: 14px;
  border-top: 1px solid #f1f4f9;
}
.quick-stat {
  appearance: none;
  border: 1px solid #eef1f6;
  background: #f8f9fc;
  border-radius: 12px;
  padding: 11px 12px;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 2px;
  cursor: pointer;
  text-align: left;
  transition: border-color 0.15s, background 0.15s;
}
.quick-stat:hover {
  border-color: #cfd9ee;
  background: #f4f6fc;
}
.quick-stat__num {
  font-size: 20px;
  font-weight: 700;
  line-height: 1.2;
  color: #101828;
}
.quick-stat__num.alert {
  color: #d97706;
}
.quick-stat__label {
  font-size: 12px;
  color: #7b8799;
}
.risk-row {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px 6px;
  margin: 0 -6px;
  border-bottom: 1px solid #f1f4f9;
  border-radius: 9px;
  cursor: pointer;
  transition: background 0.15s;
}
.risk-row:hover {
  background: #f8f9fc;
}
.risk-row:hover .risk-title {
  color: var(--boss-primary);
}
.risk-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  flex: none;
}
.risk-main {
  flex: 1;
  min-width: 0;
}
.risk-title {
  font-size: 13.5px;
}
.risk-level {
  flex: none;
  padding: 2px 7px;
  border-radius: 6px;
  font-size: 11px;
  font-weight: 600;
  line-height: 1.45;
}
.risk-level--high,
.risk-level--critical {
  background: #fef3f2;
  color: #b42318;
}
.risk-level--medium {
  background: #fffaeb;
  color: #b54708;
}
.risk-level--low,
.risk-level--info {
  background: #eff8ff;
  color: #175cd3;
}
.count-chip {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 22px;
  height: 20px;
  padding: 0 7px;
  border-radius: 999px;
  background: #fef3f2;
  color: #b42318;
  font-size: 12px;
  font-weight: 700;
}
.notice-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  padding: 13px 4px;
  border-bottom: 1px solid #f1f4f9;
  cursor: pointer;
}
.notice-row:hover .notice-title {
  color: var(--boss-primary);
}
.notice-title {
  flex: 1;
  min-width: 0;
  font-size: 13.5px;
  font-weight: 500;
}
.notice-date {
  flex: none;
  font-size: 12px;
  color: #98a2b3;
}
.empty-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  min-height: 170px;
  color: #98a2b3;
  font-size: 13px;
}
.load-empty {
  padding: 40px 0;
}
@media (max-width: 1180px) {
  .metric-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .dashboard-grid {
    grid-template-columns: minmax(0, 1fr);
  }
  .dashboard-grid > .card {
    min-height: 0;
  }
}
@media (max-width: 640px) {
  .overview {
    padding-top: 18px;
  }
  .hero {
    align-items: flex-start;
    margin-bottom: 18px;
  }
  .hero__title {
    font-size: 22px;
  }
  .hero__actions {
    width: 100%;
  }
  .sync-chip {
    flex: 1;
    min-width: 0;
    overflow: hidden;
    white-space: nowrap;
    text-overflow: ellipsis;
  }
  .metric-grid {
    gap: 10px;
    margin-bottom: 14px;
  }
  .metric-card {
    padding: 14px;
    border-radius: 14px;
  }
  .metric-card__label {
    flex-direction: column;
    align-items: flex-start;
    gap: 3px;
    min-height: 0;
  }
  .metric-card__icon {
    width: 30px;
    height: 30px;
    border-radius: 9px;
  }
  .metric-card__value {
    font-size: 24px;
    margin: 10px 0 6px;
  }
  .metric-card__sub {
    font-size: 11.5px;
  }
  .dashboard-grid {
    gap: 14px;
  }
}
</style>
