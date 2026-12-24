<template>
  <div class="page overview">
    <div class="page-head">
      <div>
        <h2 class="page-head__title">经营总览</h2>
        <p class="page-head__desc">
          三系统关键经营指标、风险与待办一屏掌握
          <span v-if="data?.generatedAt" class="muted"> · 数据生成于 {{ fmtTime(data.generatedAt) }}</span>
        </p>
      </div>
      <div class="flex items-center gap-8">
        <el-tag v-if="data?.sync" :type="data.sync.lastRunResult === 'SUCCESS' || data.sync.lastRunResult === 'OK' ? 'success' : 'info'" effect="plain">
          同步：{{ data.sync.running ? '进行中' : data.sync.lastRunResult || '待同步' }}
          <span v-if="data.sync.lastRunAt"> · {{ fmtTime(data.sync.lastRunAt) }}</span>
        </el-tag>
        <el-button type="primary" :loading="loading" :icon="Refresh" @click="load">刷新</el-button>
      </div>
    </div>

    <div v-loading="loading && !data" class="overview-body">
      <template v-if="data">
        <!-- KPI 卡片 -->
        <div class="kpi-grid">
          <div
            v-for="kpi in data.kpis || []"
            :key="kpi.key"
            class="kpi-card"
            :class="{ 'kpi-card--clickable': kpi.drill }"
            :style="{ '--kpi-color': kpiColor(kpi) }"
            @click="drillKpi(kpi)"
          >
            <div class="kpi-card__top">
              <span class="kpi-card__label">{{ kpi.label }}</span>
              <span v-if="kpi.systemCode" class="kpi-card__sys" :style="{ background: systemColor(kpi.systemCode) }">
                {{ systemName(kpi.systemCode) }}
              </span>
            </div>
            <div class="kpi-card__value">
              <template v-if="kpi.hasData === false || kpi.value === null || kpi.value === undefined">
                <span class="kpi-card__empty">暂无数据</span>
              </template>
              <template v-else>
                {{ kpi.display || fmtAmount(kpi.value) }}
                <span v-if="!kpi.display && kpi.unit" class="kpi-card__unit">{{ kpi.unit }}</span>
              </template>
            </div>
            <div class="kpi-card__foot">
              <span v-if="kpi.target !== undefined && kpi.target !== null" class="muted">
                目标 {{ fmtAmount(kpi.target) }}
                <span v-if="kpi.targetRate !== undefined && kpi.targetRate !== null"> · 达成 {{ kpi.targetRate }}%</span>
              </span>
              <span v-else-if="kpi.trend !== undefined && kpi.trend !== null" class="muted">趋势 {{ kpi.trend }}</span>
              <span v-else class="muted">&nbsp;</span>
              <el-icon v-if="kpi.drill" class="kpi-card__arrow"><ArrowRight /></el-icon>
            </div>
            <div v-if="kpi.severity && kpi.severity !== 'NORMAL'" class="kpi-card__sev" :class="'sev-' + kpi.severity">
              {{ kpi.severity === 'HIGH' ? '高关注' : kpi.severity === 'MEDIUM' ? '需关注' : '提示' }}
            </div>
          </div>
        </div>

        <!-- 三系统卡片 -->
        <div class="section-title">三系统运行状态</div>
        <div class="system-grid">
          <div
            v-for="sys in enabledSystems"
            :key="sys.systemCode"
            class="card system-card"
            :style="{ '--sys-color': sys.color || systemColor(sys.systemCode) }"
            @click="goBoard(sys.systemCode)"
          >
            <div class="system-card__head">
              <div class="system-card__ident">
                <div class="system-card__dot" />
                <div>
                  <div class="system-card__name">{{ sys.systemName || systemName(sys.systemCode) }}</div>
                  <div class="muted">{{ sys.description || sys.shortName || '' }}</div>
                </div>
              </div>
              <el-tag size="small" :type="healthType(sys)" effect="light">
                {{ healthText(sys) }}
              </el-tag>
            </div>
            <div class="system-card__body">
              <div v-if="(sys.kpiHighlights || []).length" class="system-card__kpis">
                <div v-for="(h, i) in sys.kpiHighlights || []" :key="i" class="mini-kpi">
                  <div class="mini-kpi__value">{{ h.display ?? h.value ?? '—' }}</div>
                  <div class="mini-kpi__label">{{ h.label }}</div>
                </div>
              </div>
              <div v-else class="muted" style="padding: 10px 0">暂无看板指标，点击进入系统看板查看</div>
            </div>
            <div class="system-card__foot">
              <span class="muted">数据时间：{{ fmtTime(sys.dataAsOf) }}</span>
              <span class="link">进入看板 <el-icon><ArrowRight /></el-icon></span>
            </div>
          </div>
        </div>

        <!-- 风险 + 待审批 -->
        <div class="two-col">
          <div class="card">
            <div class="card__title">
              <span>风险预警 <el-tag v-if="data.riskTotal" size="small" type="danger" round>{{ data.riskTotal }}</el-tag></span>
              <el-button text size="small" type="primary" @click="router.push('/axis')">查看业务轴</el-button>
            </div>
            <div v-if="!(data.risks || []).length" class="empty-box">暂无风险预警</div>
            <div v-for="(r, i) in data.risks || []" :key="i" class="risk-row">
              <span class="risk-dot" :style="{ background: severityColor(r.level) }" />
              <div class="risk-main">
                <div class="risk-title">
                  {{ r.title }}
                  <el-tag size="small" effect="plain" :color="systemColor(r.sourceSystem)" style="color: #fff; border: none">
                    {{ systemName(r.sourceSystem) }}
                  </el-tag>
                </div>
                <div class="muted risk-desc">{{ r.detail }}</div>
                <div class="muted risk-meta">
                  <span v-if="r.owner">负责人：{{ r.owner }}</span>
                  <span v-if="r.since"> · {{ fmtTime(r.since) }}</span>
                </div>
              </div>
              <el-tag size="small" :type="r.level === 'HIGH' ? 'danger' : r.level === 'MEDIUM' ? 'warning' : 'info'">
                {{ severityLabel(r.level) }}
              </el-tag>
            </div>
          </div>

          <div class="card">
            <div class="card__title">
              <span>待审批 <el-tag v-if="data.pendingApprovalCount" size="small" type="warning" round>{{ data.pendingApprovalCount }}</el-tag></span>
              <el-button text size="small" type="primary" @click="router.push('/approvals')">全部审批</el-button>
            </div>
            <div v-if="!(data.pendingApprovals || []).length" class="empty-box">暂无待审批事项</div>
            <div v-for="a in data.pendingApprovals || []" :key="a.key" class="pending-row" @click="router.push('/approvals')">
              <div class="pending-row__main">
                <div class="pending-row__title">{{ a.title || a.summary }}</div>
                <div class="muted">{{ a.applicantName }} · {{ a.applicantRole || '' }} · {{ fmtTime(a.createdAt) }}</div>
              </div>
              <el-tag size="small" effect="plain">{{ approvalTypeLabel(a.type) }}</el-tag>
            </div>
          </div>
        </div>

        <!-- 业务轴 + 公告/反馈/督办 -->
        <div class="two-col">
          <div class="card">
            <div class="card__title">
              <span>业务全轴动态</span>
              <div class="axis-summary">
                <span class="muted">共 {{ data.axisSummary?.total ?? 0 }} 条</span>
                <span class="muted">已关联 {{ data.axisSummary?.linked ?? 0 }}</span>
                <span class="muted">待关联 {{ data.axisSummary?.unlinked ?? 0 }}</span>
                <el-button text size="small" type="primary" @click="router.push('/axis')">进入全轴</el-button>
              </div>
            </div>
            <div v-if="!(data.axisRecent || []).length" class="empty-box">暂无业务事件</div>
            <div class="axis-list">
              <div v-for="ev in data.axisRecent || []" :key="ev.id" class="axis-item">
                <span class="axis-lane" :style="{ background: systemColor(ev.sourceSystem) }">{{ laneLabel(ev.lane) }}</span>
                <div class="axis-item__main">
                  <div class="axis-item__title">
                    {{ ev.title }}
                    <span v-if="ev.bizName" class="muted"> · {{ ev.bizName }}</span>
                  </div>
                  <div class="muted">{{ ev.summary }}</div>
                </div>
                <div class="muted axis-item__time">{{ fmtTime(ev.occurredAt) }}</div>
              </div>
            </div>
          </div>

          <div class="side-col">
            <div class="card">
              <div class="card__title">
                <span>最新公告</span>
                <el-button text size="small" type="primary" @click="router.push('/announcements')">公告中心</el-button>
              </div>
              <div v-if="!(data.announcements || []).length" class="empty-box">暂无公告</div>
              <div v-for="ann in data.announcements || []" :key="ann.id" class="ann-row" @click="router.push('/announcements')">
                <el-tag size="small" :type="announcementCategoryType(ann.category)" effect="plain">
                  {{ announcementCategoryLabel(ann.category) }}
                </el-tag>
                <span class="ann-row__title">{{ ann.title }}</span>
                <span class="muted">{{ fmtDate(ann.publishedAt || ann.createdAt) }}</span>
              </div>
            </div>

            <div class="card">
              <div class="card__title">
                <span>待办速览</span>
              </div>
              <div class="todo-grid">
                <div class="todo-tile" @click="router.push('/feedback')">
                  <div class="todo-tile__num" :class="{ alert: (data.feedbackUnread || 0) > 0 }">{{ data.feedbackUnread ?? 0 }}</div>
                  <div class="todo-tile__label">未读留言</div>
                </div>
                <div class="todo-tile" @click="router.push('/feedback')">
                  <div class="todo-tile__num">{{ data.feedbackThreads ?? 0 }}</div>
                  <div class="todo-tile__label">留言线程</div>
                </div>
                <div class="todo-tile" @click="router.push('/dispatches')">
                  <div class="todo-tile__num">{{ data.dispatchOpen ?? 0 }}</div>
                  <div class="todo-tile__label">进行中督办</div>
                </div>
                <div class="todo-tile" @click="router.push('/approvals')">
                  <div class="todo-tile__num" :class="{ alert: (data.pendingApprovalCount || 0) > 0 }">{{ data.pendingApprovalCount ?? 0 }}</div>
                  <div class="todo-tile__label">待审批</div>
                </div>
              </div>
            </div>
          </div>
        </div>
      </template>
      <el-empty v-else-if="!loading" description="暂无数据" />
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Refresh, ArrowRight } from '@element-plus/icons-vue'
import { get } from '@/api/http'
import {
  fmtAmount,
  fmtTime,
  fmtDate,
  systemColor,
  systemName,
  severityColor,
  severityLabel,
  announcementCategoryLabel,
  announcementCategoryType,
} from '@/utils/format'

const router = useRouter()
const loading = ref(false)
const data = ref<any>(null)

const enabledSystems = computed(() => (data.value?.systems || []).filter((s: any) => s.enabled !== 0 && s.enabled !== false && !['FIN', 'HR', 'SCM', 'MES', 'CS', 'OA'].includes(String(s.systemCode || '').toUpperCase())))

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

function kpiColor(kpi: any) {
  if (kpi.severity === 'HIGH') return '#ef4444'
  if (kpi.severity === 'MEDIUM') return '#f59e0b'
  if (kpi.systemCode) return systemColor(kpi.systemCode)
  return '#3b5bdb'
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

function healthText(sys: any) {
  const h = sys.health
  const status = typeof h === 'string' ? h : h?.status || sys.healthStatus
  if (!status) return '未检测'
  const up = ['UP', 'OK', 'HEALTHY'].includes(String(status).toUpperCase())
  return up ? '运行正常' : String(status)
}

function healthType(sys: any) {
  const h = sys.health
  const status = typeof h === 'string' ? h : h?.status || sys.healthStatus
  if (!status) return 'info'
  return ['UP', 'OK', 'HEALTHY'].includes(String(status).toUpperCase()) ? 'success' : 'danger'
}

function laneLabel(lane?: string) {
  switch (lane) {
    case 'SALES':
      return '销售'
    case 'TECH':
      return '技术'
    case 'EPC':
      return '工程'
    default:
      return lane || '业务'
  }
}

function approvalTypeLabel(type?: string) {
  if (type === 'ANNOUNCEMENT') return '公告审核'
  if (type === 'MANAGER_TRAVEL') return '出差审批'
  return type || '审批'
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
.overview-body {
  min-height: 200px;
}
.kpi-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(210px, 1fr));
  gap: 14px;
  margin-bottom: 6px;
}
.kpi-card {
  position: relative;
  background: #fff;
  border-radius: var(--boss-radius);
  padding: 16px 18px;
  border: 1px solid rgba(229, 231, 235, 0.8);
  box-shadow: var(--boss-shadow);
  overflow: hidden;
  transition: transform 0.15s, box-shadow 0.15s;
}
.kpi-card::before {
  content: '';
  position: absolute;
  left: 0;
  top: 0;
  bottom: 0;
  width: 4px;
  background: var(--kpi-color, #3b5bdb);
}
.kpi-card--clickable {
  cursor: pointer;
}
.kpi-card--clickable:hover {
  transform: translateY(-2px);
  box-shadow: 0 8px 20px rgba(31, 41, 55, 0.1);
}
.kpi-card__top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 8px;
}
.kpi-card__label {
  font-size: 13px;
  color: var(--boss-muted);
  font-weight: 500;
}
.kpi-card__sys {
  font-size: 10px;
  color: #fff;
  padding: 1px 6px;
  border-radius: 6px;
  white-space: nowrap;
}
.kpi-card__value {
  font-size: 26px;
  font-weight: 800;
  color: #111827;
  line-height: 1.2;
  letter-spacing: -0.5px;
}
.kpi-card__unit {
  font-size: 13px;
  font-weight: 500;
  color: var(--boss-muted);
  margin-left: 2px;
}
.kpi-card__empty {
  font-size: 18px;
  color: #9ca3af;
  font-weight: 500;
}
.kpi-card__foot {
  margin-top: 8px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  min-height: 18px;
}
.kpi-card__arrow {
  color: var(--boss-muted);
}
.kpi-card__sev {
  position: absolute;
  top: 0;
  right: 0;
  font-size: 10px;
  padding: 2px 8px;
  border-bottom-left-radius: 8px;
  color: #fff;
}
.sev-HIGH {
  background: #ef4444;
}
.sev-MEDIUM {
  background: #f59e0b;
}
.sev-LOW,
.sev-INFO {
  background: #3b82f6;
}
.section-title {
  font-size: 15px;
  font-weight: 700;
  margin: 22px 0 12px;
  color: #111827;
}
.system-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(300px, 1fr));
  gap: 14px;
}
.system-card {
  cursor: pointer;
  transition: transform 0.15s, box-shadow 0.15s;
  border-top: 3px solid var(--sys-color, #3b5bdb);
  padding: 16px 18px;
}
.system-card:hover {
  transform: translateY(-2px);
  box-shadow: 0 10px 24px rgba(31, 41, 55, 0.1);
}
.system-card__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 12px;
}
.system-card__ident {
  display: flex;
  align-items: center;
  gap: 10px;
}
.system-card__dot {
  width: 10px;
  height: 10px;
  border-radius: 50%;
  background: var(--sys-color, #3b5bdb);
  box-shadow: 0 0 0 4px color-mix(in srgb, var(--sys-color, #3b5bdb) 18%, transparent);
  flex: none;
}
.system-card__name {
  font-size: 15px;
  font-weight: 700;
  margin-bottom: 2px;
}
.system-card__kpis {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(88px, 1fr));
  gap: 8px;
}
.mini-kpi {
  background: #f8fafc;
  border-radius: 10px;
  padding: 9px 8px;
  text-align: center;
  border: 1px solid #eef2f7;
}
.mini-kpi__value {
  font-size: 17px;
  font-weight: 800;
  color: #111827;
  line-height: 1.2;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.mini-kpi__label {
  font-size: 11px;
  color: var(--boss-muted);
  margin-top: 3px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.system-card__foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px dashed var(--boss-border);
}
.link {
  color: var(--boss-primary);
  font-size: 13px;
  display: inline-flex;
  align-items: center;
  gap: 3px;
  font-weight: 600;
}
.two-col {
  display: grid;
  grid-template-columns: 1.35fr 1fr;
  gap: 14px;
  margin-top: 16px;
  align-items: start;
}
.side-col {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.empty-box {
  padding: 26px 0;
  text-align: center;
  color: #9ca3af;
  font-size: 13px;
}
.risk-row {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 10px 0;
  border-bottom: 1px solid #f1f5f9;
}
.risk-row:last-child {
  border-bottom: none;
  padding-bottom: 0;
}
.risk-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  margin-top: 6px;
  flex: none;
}
.risk-main {
  flex: 1;
  min-width: 0;
}
.risk-title {
  font-size: 14px;
  font-weight: 600;
  color: #1f2937;
  margin-bottom: 3px;
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.risk-desc {
  line-height: 1.5;
  word-break: break-word;
}
.risk-meta {
  margin-top: 3px;
}
.pending-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 10px 8px;
  border-radius: 8px;
  cursor: pointer;
  border-bottom: 1px solid #f1f5f9;
}
.pending-row:hover {
  background: #f8fafc;
}
.pending-row:last-child {
  border-bottom: none;
}
.pending-row__title {
  font-size: 14px;
  font-weight: 600;
  margin-bottom: 3px;
}
.axis-summary {
  display: flex;
  align-items: center;
  gap: 10px;
  font-size: 12px;
  font-weight: 400;
}
.axis-item {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 9px 0;
  border-bottom: 1px solid #f1f5f9;
}
.axis-item:last-child {
  border-bottom: none;
}
.axis-lane {
  color: #fff;
  font-size: 11px;
  padding: 2px 7px;
  border-radius: 6px;
  flex: none;
  margin-top: 1px;
}
.axis-item__main {
  flex: 1;
  min-width: 0;
}
.axis-item__title {
  font-size: 13.5px;
  font-weight: 600;
  margin-bottom: 2px;
}
.axis-item__time {
  white-space: nowrap;
  flex: none;
  font-size: 12px;
}
.ann-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 0;
  border-bottom: 1px solid #f1f5f9;
  cursor: pointer;
}
.ann-row:last-child {
  border-bottom: none;
}
.ann-row:hover .ann-row__title {
  color: var(--boss-primary);
}
.ann-row__title {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 13.5px;
}
.todo-grid {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 10px;
}
.todo-tile {
  background: #f8fafc;
  border: 1px solid #eef2f7;
  border-radius: 10px;
  padding: 12px;
  text-align: center;
  cursor: pointer;
  transition: all 0.15s;
}
.todo-tile:hover {
  border-color: #c7d2fe;
  background: #f5f7ff;
}
.todo-tile__num {
  font-size: 22px;
  font-weight: 800;
  color: #111827;
}
.todo-tile__num.alert {
  color: #ef4444;
}
.todo-tile__label {
  font-size: 12px;
  color: var(--boss-muted);
  margin-top: 2px;
}
@media (max-width: 1100px) {
  .two-col {
    grid-template-columns: 1fr;
  }
}
</style>
