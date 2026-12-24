<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h2 class="page-head__title">业务全轴</h2>
        <p class="page-head__desc">串联销售、技术、工程三系统的业务事件，按业务主体（bizKey）还原完整推进轨迹</p>
      </div>
      <el-button :loading="loading" :icon="Refresh" @click="reload">刷新</el-button>
    </div>

    <div class="summary-grid">
      <div class="summary-card">
        <div class="summary-card__num">{{ summary.total ?? '—' }}</div>
        <div class="summary-card__label">事件总数</div>
      </div>
      <div class="summary-card">
        <div class="summary-card__num" style="color: #10b981">{{ summary.linked ?? '—' }}</div>
        <div class="summary-card__label">已关联业务链路</div>
      </div>
      <div class="summary-card">
        <div class="summary-card__num" style="color: #f59e0b">{{ summary.unlinked ?? '—' }}</div>
        <div class="summary-card__label">未关联事件</div>
      </div>
      <div class="summary-card">
        <div class="summary-card__num" style="color: #3b5bdb">{{ summary.subjects ?? '—' }}</div>
        <div class="summary-card__label">业务主体</div>
      </div>
    </div>

    <div class="card">
      <el-tabs v-model="activeTab" @tab-change="onTabChange">
        <!-- 三车道 -->
        <el-tab-pane label="三车道视图" name="lanes">
          <div class="toolbar">
            <el-input v-model="filters.keyword" clearable placeholder="搜索事件/项目/客户" style="width: 220px" @keyup.enter="reloadLanes" @clear="reloadLanes" />
            <el-date-picker v-model="filters.since" type="date" value-format="YYYY-MM-DD" placeholder="起始日期" style="width: 150px" @change="reloadLanes" />
            <el-button type="primary" @click="reloadLanes">查询</el-button>
            <span class="muted">仅展示最近事件，点击业务链路查看完整轨迹</span>
          </div>
          <div class="lanes">
            <div v-for="lane in LANES" :key="lane.key" class="lane" :style="{ '--lane-color': lane.color }">
              <div class="lane__head">
                <span class="lane__dot" />
                <span class="lane__name">{{ lane.label }}</span>
                <span class="muted">{{ (laneEvents[lane.key] || []).length }} 条</span>
              </div>
              <div v-if="!(laneEvents[lane.key] || []).length" class="lane__empty">暂无事件</div>
              <div v-for="ev in laneEvents[lane.key] || []" :key="ev.id || ev.eventId" class="lane-card" @click="openEvent(ev)">
                <div class="lane-card__title">{{ ev.title }}</div>
                <div v-if="ev.summary" class="lane-card__summary">{{ ev.summary }}</div>
                <div class="lane-card__meta">
                  <span v-if="ev.bizName" class="lane-card__biz">{{ ev.bizName }}</span>
                  <el-tag v-if="ev.severity && ev.severity !== 'NORMAL'" size="small" :type="ev.severity === 'HIGH' ? 'danger' : 'warning'">{{ severityLabel(ev.severity) }}</el-tag>
                </div>
                <div class="lane-card__foot">
                  <span>{{ ev.actor || ev.ownerName || '—' }}</span>
                  <span>{{ fmtTime(ev.occurredAt) }}</span>
                </div>
              </div>
            </div>
          </div>
        </el-tab-pane>

        <!-- 业务链路 -->
        <el-tab-pane label="业务链路" name="chains">
          <div class="toolbar">
            <el-input v-model="chainKeyword" clearable placeholder="搜索业务 / 客户 / 负责人" style="width: 260px" @keyup.enter="loadChains" @clear="loadChains" />
            <el-button type="primary" @click="loadChains">查询</el-button>
            <span class="muted">共 {{ chainTotal }} 条链路</span>
          </div>
          <el-table v-loading="chainsLoading" :data="chains" border @row-click="openChain">
            <el-table-column label="业务 / 项目" min-width="200">
              <template #default="{ row }">
                <div class="chain-name">{{ row.bizName || row.bizKey || '—' }}</div>
                <div class="muted">{{ row.customerName || '—' }}</div>
              </template>
            </el-table-column>
            <el-table-column prop="ownerName" label="负责人" width="110" />
            <el-table-column label="金额" width="120">
              <template #default="{ row }">{{ row.amount ? fmtAmount(row.amount) : '—' }}</template>
            </el-table-column>
            <el-table-column label="覆盖系统" width="170">
              <template #default="{ row }">
                <div class="flex gap-8 flex-wrap">
                  <el-tag v-for="l in row.lanes || []" :key="l" size="small" effect="plain" :color="systemColor(l)" style="color: #fff; border: none">
                    {{ laneLabel(l) }}
                  </el-tag>
                  <span v-if="!(row.lanes || []).length" class="muted">—</span>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="事件数" width="80" align="center">
              <template #default="{ row }">{{ row.eventCount ?? 0 }}</template>
            </el-table-column>
            <el-table-column label="最近更新" width="150">
              <template #default="{ row }">{{ fmtTime(row.lastAt) }}</template>
            </el-table-column>
            <el-table-column label="操作" width="90" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" size="small" @click.stop="openChain(row)">查看链路</el-button>
              </template>
            </el-table-column>
            <template #empty><el-empty description="暂无业务链路" :image-size="60" /></template>
          </el-table>
          <div class="pagination-bar">
            <el-pagination
              v-model:current-page="chainPage"
              :page-size="chainSize"
              :total="chainTotal"
              layout="total, prev, pager, next"
              @current-change="loadChains"
            />
          </div>
        </el-tab-pane>

        <!-- 未关联事件 -->
        <el-tab-pane label="未关联事件" name="unlinked">
          <div class="toolbar">
            <el-select v-model="unlinkedSystem" clearable placeholder="全部系统" style="width: 150px" @change="loadUnlinked">
              <el-option label="销售 CRM" value="CRM" />
              <el-option label="技术支持" value="TECH" />
              <el-option label="工程管理" value="EPC" />
            </el-select>
            <el-button type="primary" @click="loadUnlinked">刷新</el-button>
            <span class="muted">尚未匹配到业务主体的事件，系统会自动按项目编号/客户等信息关联</span>
          </div>
          <el-table v-loading="unlinkedLoading" :data="unlinked" border>
            <el-table-column label="来源系统" width="110">
              <template #default="{ row }">
                <el-tag size="small" effect="plain" :color="systemColor(row.sourceSystem)" style="color: #fff; border: none">
                  {{ systemName(row.sourceSystem) }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="title" label="事件" min-width="200" />
            <el-table-column prop="summary" label="摘要" min-width="240" show-overflow-tooltip />
            <el-table-column prop="bizKey" label="业务标识" width="160" show-overflow-tooltip />
            <el-table-column prop="entityNo" label="单据编号" width="150" show-overflow-tooltip />
            <el-table-column label="发生时间" width="150">
              <template #default="{ row }">{{ fmtTime(row.occurredAt) }}</template>
            </el-table-column>
            <template #empty><el-empty description="暂无未关联事件" :image-size="60" /></template>
          </el-table>
        </el-tab-pane>

        <!-- 业务主体 -->
        <el-tab-pane label="业务主体" name="subjects">
          <div class="toolbar">
            <el-input v-model="subjectKeyword" clearable placeholder="搜索业务主体" style="width: 260px" @keyup.enter="loadSubjects" @clear="loadSubjects" />
            <el-button type="primary" @click="loadSubjects">查询</el-button>
          </div>
          <el-table v-loading="subjectsLoading" :data="subjects" border>
            <el-table-column prop="bizKey" label="业务标识" width="180" />
            <el-table-column label="业务名称" min-width="220">
              <template #default="{ row }">{{ row.bizName || row.name || '—' }}</template>
            </el-table-column>
            <el-table-column prop="customerName" label="客户" min-width="180" />
            <el-table-column prop="ownerName" label="负责人" width="110" />
            <el-table-column label="事件数" width="90" align="center">
              <template #default="{ row }">{{ row.eventCount ?? row.count ?? '—' }}</template>
            </el-table-column>
            <el-table-column label="最近时间" width="160">
              <template #default="{ row }">{{ fmtTime(row.lastAt || row.lastEventAt) }}</template>
            </el-table-column>
            <template #empty><el-empty description="暂无业务主体" :image-size="60" /></template>
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </div>

    <!-- 链路详情 -->
    <el-drawer v-model="chainVisible" :title="chainDetail?.bizName || '业务链路详情'" size="620px">
      <template v-if="chainDetail">
        <div class="drawer-section">
          <div class="flex gap-12 flex-wrap items-center">
            <el-tag v-for="l in chainDetail.lanes || []" :key="l" effect="dark" :color="systemColor(l)" style="border: none">
              {{ laneLabel(l) }}
            </el-tag>
            <span class="muted">共 {{ chainDetail.eventCount ?? 0 }} 个事件</span>
            <span class="muted">首次：{{ fmtTime(chainDetail.firstAt) }}</span>
            <span class="muted">最近：{{ fmtTime(chainDetail.lastAt) }}</span>
          </div>
          <div class="chain-info">
            <div><span class="muted">客户：</span>{{ chainDetail.customerName || '—' }}</div>
            <div><span class="muted">负责人：</span>{{ chainDetail.ownerName || '—' }}</div>
            <div><span class="muted">金额：</span>{{ chainDetail.amount ? fmtAmount(chainDetail.amount) : '—' }}</div>
            <div><span class="muted">业务标识：</span>{{ chainDetail.bizKey || '—' }}</div>
          </div>
        </div>
        <div class="drawer-section">
          <div class="drawer-section__title">轨迹时间线</div>
          <el-timeline v-if="(chainDetail.recentEvents || []).length">
            <el-timeline-item
              v-for="ev in chainDetail.recentEvents"
              :key="ev.id || ev.eventId"
              :timestamp="fmtTime(ev.occurredAt)"
              :color="systemColor(ev.sourceSystem)"
              placement="top"
            >
              <div class="tl-card" @click="openEvent(ev)">
                <div class="flex items-center gap-8 flex-wrap">
                  <el-tag size="small" effect="plain" :color="systemColor(ev.sourceSystem)" style="color: #fff; border: none">
                    {{ systemName(ev.sourceSystem) }}
                  </el-tag>
                  <span class="tl-card__title">{{ ev.title }}</span>
                  <el-tag v-if="ev.phase" size="small" effect="plain">{{ ev.phase }}</el-tag>
                </div>
                <div v-if="ev.summary" class="muted tl-card__summary">{{ ev.summary }}</div>
              </div>
            </el-timeline-item>
          </el-timeline>
          <div v-else class="muted">暂无事件</div>
          <el-button class="load-more" text type="primary" @click="loadChainEvents(chainDetail)">加载完整事件列表</el-button>
        </div>
      </template>
    </el-drawer>

    <!-- 事件详情 -->
    <el-drawer v-model="eventVisible" title="事件详情" size="520px">
      <template v-if="eventDetail">
        <div class="drawer-section">
          <div class="drawer-section__title">{{ eventDetail.title }}</div>
          <div class="pre-wrap">{{ eventDetail.summary || '—' }}</div>
        </div>
        <div class="drawer-section">
          <el-descriptions :column="1" border size="small">
            <el-descriptions-item label="来源系统">{{ systemName(eventDetail.sourceSystem) }}</el-descriptions-item>
            <el-descriptions-item label="业务车道">{{ laneLabel(eventDetail.lane) }}</el-descriptions-item>
            <el-descriptions-item label="业务主体">{{ eventDetail.bizName || eventDetail.bizKey || '—' }}</el-descriptions-item>
            <el-descriptions-item label="客户">{{ eventDetail.customerName || '—' }}</el-descriptions-item>
            <el-descriptions-item label="负责人">{{ eventDetail.ownerName || '—' }}</el-descriptions-item>
            <el-descriptions-item label="金额">{{ eventDetail.amount ? fmtAmount(eventDetail.amount) : '—' }}</el-descriptions-item>
            <el-descriptions-item label="阶段">{{ eventDetail.phase || '—' }}</el-descriptions-item>
            <el-descriptions-item label="事件类型">{{ eventDetail.eventType || '—' }}</el-descriptions-item>
            <el-descriptions-item label="单据">{{ eventDetail.entityType }} {{ eventDetail.entityNo || '' }} {{ eventDetail.entityName || '' }}</el-descriptions-item>
            <el-descriptions-item label="状态变化">{{ eventDetail.statusBefore || '—' }} → {{ eventDetail.statusAfter || '—' }}</el-descriptions-item>
            <el-descriptions-item label="操作人">{{ eventDetail.actor || '—' }}</el-descriptions-item>
            <el-descriptions-item label="发生时间">{{ fmtTime(eventDetail.occurredAt) }}</el-descriptions-item>
            <el-descriptions-item label="关联状态">{{ eventDetail.linked ? '已关联' : '未关联' }}</el-descriptions-item>
          </el-descriptions>
          <div v-if="eventDetail.refs && Object.keys(eventDetail.refs).length" style="margin-top: 12px">
            <div class="drawer-section__title">关联信息</div>
            <el-descriptions :column="2" border size="small">
              <el-descriptions-item v-for="(v, k) in eventDetail.refs" :key="k" :label="String(k)">{{ v }}</el-descriptions-item>
            </el-descriptions>
          </div>
          <div v-if="eventDetail.sourceUrl" style="margin-top: 12px">
            <el-button type="primary" plain size="small" @click="openSource(eventDetail.sourceUrl)">打开来源系统</el-button>
          </div>
        </div>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'
import { get } from '@/api/http'
import { fmtAmount, fmtTime, systemColor, systemName, severityLabel } from '@/utils/format'

const LANES = [
  { key: 'SALES', label: '销售车道', color: '#3b82f6' },
  { key: 'TECH', label: '技术车道', color: '#8b5cf6' },
  { key: 'EPC', label: '工程车道', color: '#10b981' },
]
const route = useRoute()

const loading = ref(false)
const activeTab = ref('lanes')
const summary = ref<any>({})
const filters = reactive({ keyword: '', since: '' as any })
const laneEvents = ref<Record<string, any[]>>({ SALES: [], TECH: [], EPC: [] })

const chainsLoading = ref(false)
const chains = ref<any[]>([])
const chainKeyword = ref('')
const chainPage = ref(1)
const chainSize = 20
const chainTotal = ref(0)

const chainVisible = ref(false)
const chainDetail = ref<any>(null)

const unlinkedLoading = ref(false)
const unlinked = ref<any[]>([])
const unlinkedSystem = ref('')

const subjectsLoading = ref(false)
const subjects = ref<any[]>([])
const subjectKeyword = ref('')

const eventVisible = ref(false)
const eventDetail = ref<any>(null)

async function loadSummary() {
  try {
    summary.value = (await get('/axis/summary')) || {}
  } catch {
    // 忽略
  }
}

async function reloadLanes() {
  loading.value = true
  try {
    const results = await Promise.all(
      LANES.map((l) =>
        get<{ items: any[] }>('/axis/events', {
          lane: l.key,
          keyword: filters.keyword,
          since: filters.since,
          page: 0,
          size: 30,
        }).catch(() => ({ items: [] })),
      ),
    )
    const map: Record<string, any[]> = {}
    LANES.forEach((l, i) => (map[l.key] = results[i]?.items || []))
    laneEvents.value = map
  } finally {
    loading.value = false
  }
}

async function loadChains() {
  chainsLoading.value = true
  try {
    const res = await get<any>('/axis/chains', {
      keyword: chainKeyword.value,
      limit: chainSize * chainPage.value,
    })
    const items = res?.items || []
    chainTotal.value = items.length >= chainSize * chainPage.value ? chainPage.value * chainSize + 1 : (chainPage.value - 1) * chainSize + items.length
    chains.value = items.slice((chainPage.value - 1) * chainSize, chainPage.value * chainSize)
  } catch (e: any) {
    ElMessage.error(e?.message || '加载业务链路失败')
  } finally {
    chainsLoading.value = false
  }
}

async function loadUnlinked() {
  unlinkedLoading.value = true
  try {
    const res = await get<any>('/axis/unlinked', { system: unlinkedSystem.value, limit: 100 })
    unlinked.value = res?.items || []
  } finally {
    unlinkedLoading.value = false
  }
}

async function loadSubjects() {
  subjectsLoading.value = true
  try {
    const res = await get<any>('/axis/subjects', { keyword: subjectKeyword.value, limit: 100 })
    subjects.value = res?.items || []
  } finally {
    subjectsLoading.value = false
  }
}

function onTabChange(name: any) {
  if (name === 'lanes') reloadLanes()
  else if (name === 'chains') loadChains()
  else if (name === 'unlinked') loadUnlinked()
  else if (name === 'subjects') loadSubjects()
}

async function openChain(row: any) {
  chainDetail.value = row
  chainVisible.value = true
  try {
    const res = await get<any>('/axis/chains', { keyword: row.bizKey, limit: 5 })
    const found = (res?.items || []).find((c: any) => c.bizKey === row.bizKey)
    if (found) chainDetail.value = { ...row, ...found }
  } catch {
    // 使用列表中的数据
  }
}

async function loadChainEvents(chain: any) {
  if (!chain?.bizKey) return
  try {
    const res = await get<any>('/axis/events', { bizKey: chain.bizKey, page: 0, size: 200 })
    chain.recentEvents = res?.items || []
  } catch (e: any) {
    ElMessage.error(e?.message || '加载失败')
  }
}

function openEvent(ev: any) {
  eventDetail.value = ev
  eventVisible.value = true
}

function openSource(url: string) {
  if (!url) return
  window.open(url, '_blank')
}

function laneLabel(lane?: string) {
  if (lane === 'SALES') return '销售'
  if (lane === 'TECH') return '技术'
  if (lane === 'EPC') return '工程'
  return systemName(lane)
}

async function reload() {
  loading.value = true
  try {
    await Promise.all([loadSummary(), reloadLanes()])
  } finally {
    loading.value = false
  }
  if (activeTab.value === 'chains') loadChains()
  if (activeTab.value === 'unlinked') loadUnlinked()
  if (activeTab.value === 'subjects') loadSubjects()
}

onMounted(async () => {
  if (route.query.tab && ['lanes', 'chains', 'unlinked', 'subjects'].includes(String(route.query.tab))) {
    activeTab.value = String(route.query.tab)
  }
  await loadSummary()
  onTabChange(activeTab.value)
})
</script>

<style scoped>
.summary-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(170px, 1fr));
  gap: 12px;
  margin-bottom: 14px;
}
.summary-card {
  background: #fff;
  border-radius: 12px;
  padding: 14px 18px;
  border: 1px solid var(--boss-border);
  box-shadow: var(--boss-shadow);
}
.summary-card__num {
  font-size: 26px;
  font-weight: 800;
  color: #111827;
  line-height: 1.2;
}
.summary-card__label {
  font-size: 12.5px;
  color: var(--boss-muted);
  margin-top: 4px;
}
.lanes {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 14px;
  align-items: start;
}
.lane {
  background: #f8fafc;
  border-radius: 12px;
  padding: 12px;
  border: 1px solid var(--boss-border);
  min-height: 180px;
}
.lane__head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
  font-weight: 700;
  color: #111827;
}
.lane__dot {
  width: 9px;
  height: 9px;
  border-radius: 50%;
  background: var(--lane-color);
  box-shadow: 0 0 0 4px color-mix(in srgb, var(--lane-color) 18%, transparent);
}
.lane__name {
  font-size: 14px;
}
.lane__empty {
  text-align: center;
  color: #9ca3af;
  padding: 30px 0;
  font-size: 13px;
}
.lane-card {
  background: #fff;
  border-radius: 10px;
  padding: 10px 12px;
  margin-bottom: 9px;
  border: 1px solid #eef2f7;
  border-left: 3px solid var(--lane-color);
  cursor: pointer;
  transition: all 0.15s;
}
.lane-card:hover {
  box-shadow: 0 6px 16px rgba(31, 41, 55, 0.08);
  transform: translateY(-1px);
}
.lane-card__title {
  font-size: 13.5px;
  font-weight: 650;
  margin-bottom: 4px;
  word-break: break-word;
}
.lane-card__summary {
  font-size: 12.5px;
  color: #4b5563;
  line-height: 1.5;
  margin-bottom: 6px;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.lane-card__meta {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  margin-bottom: 5px;
}
.lane-card__biz {
  font-size: 11.5px;
  color: #6b7280;
  background: #f3f4f6;
  padding: 1px 6px;
  border-radius: 5px;
}
.lane-card__foot {
  display: flex;
  justify-content: space-between;
  font-size: 11.5px;
  color: #9ca3af;
}
.chain-name {
  font-weight: 600;
  color: #1f2937;
}
.chain-info {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 8px 16px;
  margin-top: 12px;
  font-size: 13.5px;
}
.tl-card {
  background: #fff;
  border: 1px solid var(--boss-border);
  border-radius: 10px;
  padding: 9px 11px;
  cursor: pointer;
}
.tl-card:hover {
  border-color: #c7d2fe;
}
.tl-card__title {
  font-size: 13.5px;
  font-weight: 600;
}
.tl-card__summary {
  margin-top: 4px;
  line-height: 1.5;
}
.load-more {
  margin-top: 4px;
}
@media (max-width: 900px) {
  .lanes {
    grid-template-columns: 1fr;
  }
}
</style>
