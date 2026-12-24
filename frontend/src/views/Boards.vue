<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h2 class="page-head__title">系统看板</h2>
        <p class="page-head__desc">销售、技术、工程三系统标准化经营看板，数据由各系统实时同步</p>
      </div>
      <div class="flex items-center gap-8">
        <el-button v-if="current" :loading="refreshing" type="primary" :icon="Refresh" @click="refreshSystem">
          同步{{ current.systemName || systemName(active) }}
        </el-button>
      </div>
    </div>

    <div class="board-tabs">
      <div
        v-for="s in enabledSystems"
        :key="s.systemCode"
        class="board-tab"
        :class="{ 'board-tab--active': active === s.systemCode }"
        :style="{ '--tab-color': s.color || systemColor(s.systemCode) }"
        @click="selectSystem(s.systemCode)"
      >
        <span class="board-tab__dot" />
        <span>{{ s.systemName || systemName(s.systemCode) }}</span>
        <el-tag size="small" :type="sysHealthType(s)" effect="plain">{{ sysHealthText(s) }}</el-tag>
      </div>
      <div v-if="reservedSystems.length" class="board-reserved">
        预留扩展：<span v-for="s in reservedSystems" :key="s.systemCode">{{ s.shortName || s.systemName }} </span>
      </div>
    </div>

    <div v-loading="loading" class="board-body">
      <template v-if="board">
        <div class="board-meta card">
          <div class="board-meta__left">
            <div class="board-meta__name" :style="{ color: systemColor(active) }">
              {{ board.meta?.systemName || systemName(active) }}
            </div>
            <div class="muted">
              看板更新：{{ fmtTime(board.meta?.boardUpdatedAt) }} · 最近同步：{{ fmtTime(board.meta?.lastSyncAt) }}
              <span v-if="board.meta?.lastSyncResult"> · {{ board.meta.lastSyncResult }}</span>
              <span v-if="board.meta?.lastSyncMessage">（{{ board.meta.lastSyncMessage }}）</span>
            </div>
          </div>
          <div class="flex items-center gap-8">
            <el-tag :type="board.meta?.health?.status === 'UP' || board.meta?.health === 'UP' ? 'success' : 'info'" effect="light">
              {{ healthLabel(board.meta?.health) }}
            </el-tag>
            <el-tag v-if="board.counts" type="info" effect="plain">
              数据量：{{ Object.entries(board.counts || {}).map(([k, v]) => `${k} ${v}`).join(' · ') || '—' }}
            </el-tag>
          </div>
        </div>

        <div v-if="(board.kpis || []).length" class="kpi-grid">
          <div v-for="kpi in board.kpis" :key="kpi.key" class="kpi-card" :class="{ 'kpi-card--alert': kpi.severity === 'HIGH' }">
            <div class="kpi-card__label">{{ kpi.label }}</div>
            <div class="kpi-card__value">
              <template v-if="kpi.hasData === false || kpi.value === null || kpi.value === undefined">
                <span class="kpi-empty">暂无数据</span>
              </template>
              <template v-else>
                {{ kpi.display || fmtAmount(kpi.value) }}
                <span v-if="!kpi.display && kpi.unit" class="kpi-card__unit">{{ kpi.unit }}</span>
              </template>
            </div>
            <div class="muted kpi-card__sub">{{ kpi.sub || kpi.description || kpi.key }}</div>
          </div>
        </div>

        <div v-if="(board.risks || []).length" class="card risk-card">
          <div class="card__title">
            <span>风险提示 <el-tag size="small" type="danger" round>{{ board.risks.length }}</el-tag></span>
          </div>
          <div v-for="(r, i) in board.risks" :key="i" class="risk-row">
            <span class="risk-dot" :style="{ background: severityColor(r.level) }" />
            <div class="risk-main">
              <div class="risk-title">
                {{ r.title }}
                <el-tag size="small" :type="r.level === 'HIGH' ? 'danger' : r.level === 'MEDIUM' ? 'warning' : 'info'">
                  {{ severityLabel(r.level) }}
                </el-tag>
                <span v-if="r.amount" class="muted">金额：{{ fmtAmount(r.amount) }}</span>
              </div>
              <div class="muted">{{ r.detail }}</div>
              <div class="muted">
                <span v-if="r.owner">负责人：{{ r.owner }}</span>
                <span v-if="r.since"> · {{ fmtTime(r.since) }}</span>
                <span v-if="r.sourceUrl"> · <a :href="r.sourceUrl" target="_blank" class="src-link">查看来源</a></span>
              </div>
            </div>
          </div>
        </div>

        <div class="sections-grid">
          <div
            v-for="sec in board.sections || []"
            :key="sec.key"
            class="card section-card"
            :class="{ 'section-card--wide': sec.type === 'table' }"
          >
            <div class="card__title"><span>{{ sec.title }}</span></div>

            <!-- cards -->
            <template v-if="sec.type === 'cards'">
              <div class="sec-cards">
                <div
                  v-for="(item, i) in sec.data?.items || []"
                  :key="i"
                  class="sec-card"
                  :style="{ '--c': item.color || systemColor(active) }"
                >
                  <div class="sec-card__value">{{ item.value ?? '—' }}</div>
                  <div class="sec-card__label">{{ item.label }}</div>
                  <div v-if="item.sub" class="sec-card__sub">{{ item.sub }}</div>
                </div>
              </div>
            </template>

            <!-- bar-chart -->
            <template v-else-if="sec.type === 'bar-chart'">
              <div v-if="!(sec.data?.labels || []).length" class="empty-box">暂无数据</div>
              <div v-else class="bar-list">
                <div v-for="(label, i) in sec.data.labels" :key="i" class="bar-row">
                  <div class="bar-row__label" :title="label">{{ label }}</div>
                  <div class="bar-row__track">
                    <div
                      class="bar-row__fill"
                      :style="{ width: barWidth(sec.data.values?.[i], sec.data.values), background: systemColor(active) }"
                    />
                  </div>
                  <div class="bar-row__value">{{ sec.data.values?.[i] ?? 0 }}{{ sec.data.unit || '' }}</div>
                </div>
              </div>
            </template>

            <!-- table -->
            <template v-else-if="sec.type === 'table'">
              <el-table :data="sec.data?.rows || []" size="small" border max-height="420" style="width: 100%">
                <el-table-column
                  v-for="col in sec.data?.columns || []"
                  :key="col.key"
                  :prop="col.key"
                  :label="col.label"
                  min-width="110"
                  show-overflow-tooltip
                >
                  <template #default="{ row }">
                    <span>{{ cellText(row[col.key]) }}</span>
                  </template>
                </el-table-column>
                <template #empty><el-empty description="暂无数据" :image-size="50" /></template>
              </el-table>
            </template>

            <!-- list -->
            <template v-else-if="sec.type === 'list'">
              <div v-if="!(sec.data?.items || []).length" class="empty-box">暂无数据</div>
              <div v-for="(item, i) in sec.data?.items || []" :key="i" class="list-row">
                <span class="list-dot" :style="{ background: severityColor(item.level) }" />
                <div class="list-main">
                  <div class="list-title">{{ item.title }}</div>
                  <div v-if="item.sub" class="muted">{{ item.sub }}</div>
                </div>
                <div class="list-right">
                  <span v-if="item.extra" class="list-extra">{{ item.extra }}</span>
                  <span class="muted">{{ fmtTime(item.time) }}</span>
                </div>
              </div>
            </template>

            <!-- 未知类型兜底 -->
            <template v-else>
              <pre class="raw-json">{{ JSON.stringify(sec.data, null, 2) }}</pre>
            </template>
          </div>
        </div>
      </template>
      <el-empty v-else-if="!loading" description="暂无看板数据" />
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'
import { get, post } from '@/api/http'
import { fmtAmount, fmtTime, systemColor, systemName, severityColor, severityLabel } from '@/utils/format'

const route = useRoute()
const router = useRouter()
const systems = ref<any[]>([])
const active = ref('CRM')
const board = ref<any>(null)
const loading = ref(false)
const refreshing = ref(false)

const enabledSystems = computed(() =>
  systems.value.filter((s) => s.enabled !== 0 && s.enabled !== false && ['CRM', 'TECH', 'EPC'].includes(String(s.systemCode).toUpperCase())),
)
const reservedSystems = computed(() =>
  systems.value.filter((s) => !['CRM', 'TECH', 'EPC'].includes(String(s.systemCode).toUpperCase())),
)
const current = computed(() => enabledSystems.value.find((s) => s.systemCode === active.value))

async function loadSystems() {
  try {
    const res = await get<any>('/settings/systems')
    systems.value = res?.items || []
  } catch (e: any) {
    ElMessage.error(e?.message || '加载系统列表失败')
  }
}

async function loadBoard() {
  if (!active.value) return
  loading.value = true
  try {
    board.value = await get(`/systems/${active.value}/board`)
  } catch (e: any) {
    board.value = null
    ElMessage.error(e?.message || '加载看板失败')
  } finally {
    loading.value = false
  }
}

function selectSystem(code: string) {
  active.value = code
  router.replace({ path: '/boards', query: { system: code } })
}

async function refreshSystem() {
  refreshing.value = true
  try {
    await post(`/systems/${active.value}/refresh`)
    ElMessage.success('已触发同步')
    await loadBoard()
  } catch (e: any) {
    ElMessage.error(e?.message || '同步失败')
  } finally {
    refreshing.value = false
  }
}

function healthLabel(h: any) {
  const s = typeof h === 'string' ? h : h?.status
  if (!s) return '未检测'
  return ['UP', 'OK', 'HEALTHY'].includes(String(s).toUpperCase()) ? '运行正常' : String(s)
}
function sysHealthText(s: any) {
  const h = s.healthStatus || s.health
  if (!h) return '未知'
  return ['UP', 'OK', 'HEALTHY'].includes(String(h).toUpperCase()) ? '正常' : String(h)
}
function sysHealthType(s: any) {
  const h = s.healthStatus || s.health
  return ['UP', 'OK', 'HEALTHY'].includes(String(h || '').toUpperCase()) ? 'success' : 'info'
}

function barWidth(v: any, values: any[] = []) {
  const nums = (values || []).map((x) => Number(x) || 0)
  const max = Math.max(1, ...nums)
  return Math.max(2, Math.round(((Number(v) || 0) / max) * 100)) + '%'
}

function cellText(v: any) {
  if (v === null || v === undefined) return '—'
  if (typeof v === 'object') return JSON.stringify(v)
  return String(v)
}

watch(active, () => {
  board.value = null
  loadBoard()
})

onMounted(async () => {
  await loadSystems()
  const q = String(route.query.system || '').toUpperCase()
  if (['CRM', 'TECH', 'EPC'].includes(q)) {
    active.value = q
  } else if (enabledSystems.value.length) {
    active.value = enabledSystems.value[0].systemCode
  }
  await loadBoard()
})
</script>

<style scoped>
.board-tabs {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 14px;
}
.board-tab {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 9px 16px;
  background: #fff;
  border-radius: 12px;
  border: 1px solid var(--boss-border);
  cursor: pointer;
  font-weight: 600;
  font-size: 14px;
  color: #374151;
  transition: all 0.15s;
}
.board-tab:hover {
  border-color: var(--tab-color);
}
.board-tab--active {
  border-color: var(--tab-color);
  color: var(--tab-color);
  box-shadow: 0 4px 14px color-mix(in srgb, var(--tab-color) 22%, transparent);
  background: #fff;
}
.board-tab__dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--tab-color);
}
.board-reserved {
  font-size: 12px;
  color: #9ca3af;
  margin-left: 6px;
}
.board-meta {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 14px;
  padding: 12px 16px;
}
.board-meta__name {
  font-size: 17px;
  font-weight: 800;
  margin-bottom: 3px;
}
.kpi-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(170px, 1fr));
  gap: 12px;
  margin-bottom: 14px;
}
.kpi-card {
  background: #fff;
  border-radius: 12px;
  padding: 14px 16px;
  border: 1px solid var(--boss-border);
  box-shadow: var(--boss-shadow);
}
.kpi-card--alert {
  border-color: #fecaca;
  background: #fffafa;
}
.kpi-card__label {
  font-size: 12.5px;
  color: var(--boss-muted);
  margin-bottom: 6px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.kpi-card__value {
  font-size: 24px;
  font-weight: 800;
  color: #111827;
  line-height: 1.2;
}
.kpi-card__unit {
  font-size: 12px;
  color: var(--boss-muted);
  font-weight: 500;
}
.kpi-empty {
  font-size: 16px;
  color: #9ca3af;
  font-weight: 500;
}
.kpi-card__sub {
  margin-top: 5px;
  font-size: 11.5px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.risk-card {
  margin-bottom: 14px;
}
.risk-row {
  display: flex;
  gap: 10px;
  padding: 9px 0;
  border-bottom: 1px solid #f1f5f9;
}
.risk-row:last-child {
  border-bottom: none;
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
  margin-bottom: 3px;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.src-link {
  color: var(--boss-primary);
  text-decoration: none;
}
.sections-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(380px, 1fr));
  gap: 14px;
}
.section-card--wide {
  grid-column: 1 / -1;
}
.empty-box {
  padding: 26px 0;
  text-align: center;
  color: #9ca3af;
  font-size: 13px;
}
.sec-cards {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(120px, 1fr));
  gap: 10px;
}
.sec-card {
  border-radius: 10px;
  padding: 12px;
  background: color-mix(in srgb, var(--c) 7%, #fff);
  border: 1px solid color-mix(in srgb, var(--c) 18%, #fff);
  border-left: 3px solid var(--c);
}
.sec-card__value {
  font-size: 21px;
  font-weight: 800;
  color: #111827;
  line-height: 1.2;
}
.sec-card__label {
  font-size: 12.5px;
  color: #4b5563;
  margin-top: 4px;
}
.sec-card__sub {
  font-size: 11px;
  color: #9ca3af;
  margin-top: 2px;
}
.bar-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 4px 0;
}
.bar-row {
  display: flex;
  align-items: center;
  gap: 10px;
}
.bar-row__label {
  width: 110px;
  flex: none;
  font-size: 13px;
  color: #4b5563;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  text-align: right;
}
.bar-row__track {
  flex: 1;
  height: 16px;
  background: #f1f5f9;
  border-radius: 8px;
  overflow: hidden;
}
.bar-row__fill {
  height: 100%;
  border-radius: 8px;
  transition: width 0.4s ease;
  min-width: 3px;
}
.bar-row__value {
  width: 70px;
  flex: none;
  font-size: 13px;
  font-weight: 600;
  color: #1f2937;
}
.list-row {
  display: flex;
  align-items: flex-start;
  gap: 9px;
  padding: 9px 0;
  border-bottom: 1px solid #f1f5f9;
}
.list-row:last-child {
  border-bottom: none;
}
.list-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  margin-top: 6px;
  flex: none;
}
.list-main {
  flex: 1;
  min-width: 0;
}
.list-title {
  font-size: 13.5px;
  font-weight: 600;
  margin-bottom: 2px;
  word-break: break-word;
}
.list-right {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 2px;
  flex: none;
  font-size: 12px;
}
.list-extra {
  font-weight: 600;
  color: #374151;
}
.raw-json {
  font-size: 12px;
  background: #f8fafc;
  padding: 10px;
  border-radius: 8px;
  overflow: auto;
  max-height: 260px;
}
@media (max-width: 700px) {
  .sections-grid {
    grid-template-columns: 1fr;
  }
  .bar-row__label {
    width: 76px;
  }
}
</style>
