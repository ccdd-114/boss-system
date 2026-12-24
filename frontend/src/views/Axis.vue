<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h2 class="page-head__title">业务全轴</h2>
        <p class="page-head__desc">销售、技术、工程三系统事件汇成一条业务时间线</p>
      </div>
      <el-button :loading="loading" :icon="Refresh" @click="reload">刷新</el-button>
    </div>

    <div class="summary-grid">
      <div class="summary-card">
        <div class="summary-card__num">{{ summary.total ?? '—' }}</div>
        <div class="summary-card__label">全部事件</div>
      </div>
      <div class="summary-card">
        <div class="summary-card__num" style="color: #0e9384">{{ summary.linked ?? '—' }}</div>
        <div class="summary-card__label">已关联业务</div>
      </div>
      <div class="summary-card">
        <div class="summary-card__num" style="color: #d97706">{{ summary.unlinked ?? '—' }}</div>
        <div class="summary-card__label">待关联事件</div>
      </div>
      <div class="summary-card">
        <div class="summary-card__num" style="color: #3155d9">{{ summary.subjects ?? '—' }}</div>
        <div class="summary-card__label">业务主体</div>
      </div>
    </div>

    <div class="card axis-card">
      <el-tabs v-model="activeTab" @tab-change="onTabChange">
        <!-- 统一业务时间轴 -->
        <el-tab-pane label="业务时间轴" name="timeline">
          <div class="toolbar">
            <el-radio-group v-model="filters.system" @change="loadTimeline(true)">
              <el-radio-button value="">全部系统</el-radio-button>
              <el-radio-button value="CRM">销售</el-radio-button>
              <el-radio-button value="TECH">技术</el-radio-button>
              <el-radio-button value="EPC">工程</el-radio-button>
            </el-radio-group>
            <el-input
              v-model="filters.keyword"
              clearable
              placeholder="搜索事件 / 项目 / 客户"
              style="width: 220px"
              @keyup.enter="loadTimeline(true)"
              @clear="loadTimeline(true)"
            />
            <el-date-picker
              v-model="filters.since"
              type="date"
              value-format="YYYY-MM-DD"
              placeholder="起始日期"
              style="width: 150px"
              @change="loadTimeline(true)"
            />
            <el-button type="primary" @click="loadTimeline(true)">查询</el-button>
            <span class="muted">共 {{ axisTotal }} 条事件</span>
          </div>

          <div v-loading="axisLoading" class="axis-wrap">
            <div v-if="!axisEvents.length && !axisLoading" class="axis-empty">
              <el-empty description="暂无业务事件" :image-size="70" />
            </div>
            <div v-else class="timeline">
              <template v-for="(ev, i) in axisEvents" :key="ev.id || ev.eventId || i">
                <div v-if="i === 0 || !sameDay(ev.occurredAt, axisEvents[i - 1].occurredAt)" class="timeline-day">
                  {{ dayLabel(ev.occurredAt) }}
                </div>
                <div class="timeline-item">
                  <div class="timeline-time" :title="fmtTime(ev.occurredAt)">{{ timeOnly(ev.occurredAt) }}</div>
                  <div class="timeline-rail">
                    <span class="timeline-node" :style="{ background: systemColor(ev.sourceSystem) }" />
                  </div>
                  <div class="timeline-card" @click="openEvent(ev)">
                    <div class="timeline-card__head">
                      <span class="sys-badge" :style="{ '--c': systemColor(ev.sourceSystem) }">
                        {{ systemName(ev.sourceSystem) }}
                      </span>
                      <span class="timeline-card__title">{{ ev.title }}</span>
                      <el-tag
                        v-if="ev.severity && ev.severity !== 'NORMAL'"
                        size="small"
                        :type="ev.severity === 'HIGH' || ev.severity === 'CRITICAL' ? 'danger' : 'warning'"
                      >
                        {{ severityLabel(ev.severity) }}
                      </el-tag>
                    </div>
                    <div v-if="ev.summary" class="timeline-card__summary">{{ ev.summary }}</div>
                    <div v-if="hasMeta(ev)" class="timeline-card__meta">
                      <span v-if="ev.bizName">业务：{{ ev.bizName }}</span>
                      <span v-if="ev.customerName">客户：{{ ev.customerName }}</span>
                      <span v-if="ev.phase">{{ ev.phase }}</span>
                      <span v-if="ev.actor || ev.ownerName">{{ ev.actor || ev.ownerName }}</span>
                    </div>
                  </div>
                </div>
              </template>
              <div v-if="axisEvents.length < axisTotal" class="load-more">
                <el-button :loading="axisLoading" @click="loadMore">加载更多</el-button>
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
            <el-table-column label="覆盖系统" width="190">
              <template #default="{ row }">
                <div class="flex gap-8 flex-wrap">
                  <span
                    v-for="l in row.lanes || []"
                    :key="l"
                    class="sys-badge"
                    :style="{ '--c': systemColor(laneToSystem(l)) }"
                  >
                    {{ systemName(laneToSystem(l)) }}
                  </span>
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
            <span class="muted">尚未匹配到业务主体的事件，系统会自动按项目编号 / 客户等信息关联</span>
          </div>
          <el-table v-loading="unlinkedLoading" :data="unlinked" border>
            <el-table-column label="来源系统" width="110">
              <template #default="{ row }">
                <span class="sys-badge" :style="{ '--c': systemColor(row.sourceSystem) }">{{ systemName(row.sourceSystem) }}</span>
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
          <div class="flex gap-8 flex-wrap items-center">
            <span
              v-for="l in chainDetail.lanes || []"
              :key="l"
              class="sys-badge"
              :style="{ '--c': systemColor(laneToSystem(l)) }"
            >
              {{ systemName(laneToSystem(l)) }}
            </span>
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
          <div class="drawer-section__title">完整轨迹</div>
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
                  <span class="sys-badge" :style="{ '--c': systemColor(ev.sourceSystem) }">
                    {{ systemName(ev.sourceSystem) }}
                  </span>
                  <span class="tl-card__title">{{ ev.title }}</span>
                  <el-tag v-if="ev.phase" size="small" effect="plain">{{ ev.phase }}</el-tag>
                </div>
                <div v-if="ev.summary" class="muted tl-card__summary">{{ ev.summary }}</div>
              </div>
            </el-timeline-item>
          </el-timeline>
          <div v-else class="muted">暂无事件</div>
          <el-button class="load-more-btn" text type="primary" @click="loadChainEvents(chainDetail)">加载完整事件列表</el-button>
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
            <el-descriptions-item label="业务">{{ eventDetail.bizName || eventDetail.bizKey || '—' }}</el-descriptions-item>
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
import { fmtAmount, fmtDate, fmtTime, systemColor, systemName, severityLabel } from '@/utils/format'

const route = useRoute()

const loading = ref(false)
const activeTab = ref('timeline')
const summary = ref<any>({})

const filters = reactive({ system: '', keyword: '', since: '' as any })
const axisEvents = ref<any[]>([])
const axisTotal = ref(0)
const axisPage = ref(0)
const axisSize = 40
const axisLoading = ref(false)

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

async function loadTimeline(reset = true) {
  if (reset) {
    axisPage.value = 0
  }
  axisLoading.value = true
  try {
    const res = await get<any>('/axis/events', {
      system: filters.system,
      keyword: filters.keyword,
      since: filters.since,
      page: axisPage.value,
      size: axisSize,
    })
    const items = res?.items || []
    axisEvents.value = reset ? items : [...axisEvents.value, ...items]
    axisTotal.value = Number(res?.total ?? axisEvents.value.length)
  } catch (e: any) {
    ElMessage.error(e?.message || '加载业务时间轴失败')
  } finally {
    axisLoading.value = false
  }
}

function loadMore() {
  axisPage.value += 1
  loadTimeline(false)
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
  if (name === 'timeline') loadTimeline(true)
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

function laneToSystem(lane?: string) {
  if (lane === 'SALES') return 'CRM'
  if (lane === 'TECH') return 'TECH'
  if (lane === 'EPC') return 'EPC'
  return lane || 'CRM'
}

function timeOnly(v?: string | null) {
  const s = fmtTime(v)
  return s.length >= 16 ? s.slice(11, 16) : '—'
}

function sameDay(a?: string | null, b?: string | null) {
  return fmtDate(a) === fmtDate(b)
}

function dayLabel(v?: string | null) {
  const s = fmtDate(v)
  if (s === '—') return '时间未知'
  const d = new Date(s + 'T00:00:00')
  if (Number.isNaN(d.getTime())) return s
  const today = new Date()
  const yesterday = new Date(today.getFullYear(), today.getMonth(), today.getDate() - 1)
  const todayKey = `${today.getFullYear()}-${String(today.getMonth() + 1).padStart(2, '0')}-${String(today.getDate()).padStart(2, '0')}`
  const yesterdayKey = `${yesterday.getFullYear()}-${String(yesterday.getMonth() + 1).padStart(2, '0')}-${String(yesterday.getDate()).padStart(2, '0')}`
  const text = new Intl.DateTimeFormat('zh-CN', { month: 'long', day: 'numeric', weekday: 'short' }).format(d)
  if (s === todayKey) return `今天 · ${text}`
  if (s === yesterdayKey) return `昨天 · ${text}`
  return text
}

function hasMeta(ev: any) {
  return Boolean(ev.bizName || ev.customerName || ev.phase || ev.actor || ev.ownerName)
}

async function reload() {
  loading.value = true
  try {
    await Promise.all([loadSummary(), loadTimeline(true)])
  } finally {
    loading.value = false
  }
  if (activeTab.value === 'chains') loadChains()
  if (activeTab.value === 'unlinked') loadUnlinked()
  if (activeTab.value === 'subjects') loadSubjects()
}

onMounted(async () => {
  const q = String(route.query.tab || '')
  if (['timeline', 'lanes', 'chains', 'unlinked', 'subjects'].includes(q)) {
    activeTab.value = q === 'lanes' ? 'timeline' : q
  }
  await loadSummary()
  onTabChange(activeTab.value)
})
</script>

<style scoped>
.summary-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 14px;
  margin-bottom: 16px;
}
.summary-card {
  background: #fff;
  border-radius: 14px;
  padding: 16px 18px;
  border: 1px solid var(--boss-border);
  box-shadow: var(--boss-shadow);
}
.summary-card__num {
  font-size: 25px;
  font-weight: 700;
  color: #101828;
  line-height: 1.2;
  letter-spacing: -0.4px;
}
.summary-card__label {
  font-size: 12.5px;
  color: var(--boss-muted);
  margin-top: 4px;
}
.axis-card {
  padding-top: 10px;
}
.axis-wrap {
  min-height: 220px;
}
.axis-empty {
  padding: 20px 0;
}
.timeline {
  position: relative;
  padding: 4px 0 8px;
}
.timeline-day {
  padding-left: 96px;
  margin: 18px 0 10px;
  font-size: 12px;
  font-weight: 600;
  color: #98a2b3;
  letter-spacing: 0.2px;
}
.timeline-day:first-child {
  margin-top: 4px;
}
.timeline-item {
  display: grid;
  grid-template-columns: 78px 18px minmax(0, 1fr);
  gap: 0 10px;
  align-items: stretch;
}
.timeline-time {
  padding-top: 13px;
  text-align: right;
  font-size: 12px;
  color: #98a2b3;
  font-variant-numeric: tabular-nums;
  line-height: 1.4;
}
.timeline-rail {
  position: relative;
  display: flex;
  justify-content: center;
}
.timeline-rail::before {
  content: '';
  position: absolute;
  top: 0;
  bottom: 0;
  width: 1px;
  background: #e4e9f2;
}
.timeline-item:last-child .timeline-rail::before {
  bottom: 22px;
}
.timeline-node {
  position: relative;
  z-index: 1;
  width: 9px;
  height: 9px;
  margin-top: 19px;
  border-radius: 50%;
  box-shadow: 0 0 0 3px #fff;
}
.timeline-card {
  background: #fff;
  border: 1px solid var(--boss-border);
  border-radius: 12px;
  padding: 12px 14px;
  margin-bottom: 10px;
  cursor: pointer;
  transition: border-color 0.15s, box-shadow 0.15s, transform 0.15s;
}
.timeline-card:hover {
  border-color: #cfd9ee;
  box-shadow: 0 8px 20px rgba(15, 23, 42, 0.06);
  transform: translateY(-1px);
}
.timeline-card__head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.timeline-card__title {
  flex: 1;
  min-width: 0;
  font-size: 14px;
  font-weight: 600;
  color: #1d2939;
  line-height: 1.45;
}
.timeline-card__summary {
  margin-top: 5px;
  font-size: 12.5px;
  color: #667085;
  line-height: 1.55;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.timeline-card__meta {
  margin-top: 8px;
  display: flex;
  flex-wrap: wrap;
  gap: 4px 14px;
  font-size: 12px;
  color: #98a2b3;
}
.sys-badge {
  --c: #3155d9;
  display: inline-flex;
  align-items: center;
  flex: none;
  padding: 2px 8px;
  border-radius: 6px;
  font-size: 11.5px;
  font-weight: 600;
  line-height: 1.45;
  color: var(--c);
  background: color-mix(in srgb, var(--c) 11%, #ffffff);
}
.load-more {
  display: flex;
  justify-content: center;
  padding: 8px 0 4px 96px;
}
.load-more-btn {
  margin-top: 4px;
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
@media (max-width: 900px) {
  .summary-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 10px;
  }
  .timeline-item {
    grid-template-columns: 46px 16px minmax(0, 1fr);
    gap: 0 6px;
  }
  .timeline-day {
    padding-left: 68px;
  }
  .load-more {
    padding-left: 68px;
  }
}
</style>
