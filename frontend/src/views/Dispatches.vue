<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h2 class="page-head__title">督办台账</h2>
        <p class="page-head__desc">对重点事项建立督办台账，跟踪进度、责任人、截止时间与逾期情况</p>
      </div>
      <div class="flex gap-8">
        <el-button :loading="loading" :icon="Refresh" @click="load">刷新</el-button>
        <el-button type="primary" :icon="Plus" @click="openCreate">新建督办</el-button>
      </div>
    </div>

    <div class="stats-grid">
      <div class="stat-card stat-card--blue" @click="filterByStatus('OPEN')">
        <div class="stat-card__num">{{ stats.OPEN ?? 0 }}</div>
        <div class="stat-card__label">待处理</div>
      </div>
      <div class="stat-card stat-card--amber" @click="filterByStatus('IN_PROGRESS')">
        <div class="stat-card__num">{{ stats.IN_PROGRESS ?? 0 }}</div>
        <div class="stat-card__label">进行中</div>
      </div>
      <div class="stat-card stat-card--green" @click="filterByStatus('DONE')">
        <div class="stat-card__num">{{ stats.DONE ?? 0 }}</div>
        <div class="stat-card__label">已完成</div>
      </div>
      <div class="stat-card stat-card--gray" @click="filterByStatus('CANCELED')">
        <div class="stat-card__num">{{ stats.CANCELED ?? 0 }}</div>
        <div class="stat-card__label">已取消</div>
      </div>
      <div class="stat-card stat-card--red" @click="filterByStatus('')">
        <div class="stat-card__num">{{ stats.OVERDUE ?? 0 }}</div>
        <div class="stat-card__label">已逾期</div>
      </div>
    </div>

    <div class="card">
      <div class="toolbar">
        <el-select v-model="filters.status" clearable placeholder="全部状态" style="width: 140px" @change="search">
          <el-option label="待处理" value="OPEN" />
          <el-option label="进行中" value="IN_PROGRESS" />
          <el-option label="已完成" value="DONE" />
          <el-option label="已取消" value="CANCELED" />
        </el-select>
        <el-input v-model="filters.keyword" clearable placeholder="搜索标题/内容/负责人" style="width: 240px" @keyup.enter="search" @clear="search" />
        <el-button type="primary" @click="search">查询</el-button>
      </div>

      <el-table v-loading="loading" :data="items" border @row-click="openDetail">
        <el-table-column label="督办事项" min-width="260">
          <template #default="{ row }">
            <div class="d-title">
              {{ row.title }}
              <el-tag v-if="row.overdue" size="small" type="danger" effect="dark">逾期</el-tag>
            </div>
            <div class="muted d-content">{{ row.content }}</div>
          </template>
        </el-table-column>
        <el-table-column prop="category" label="分类" width="110" />
        <el-table-column prop="ownerName" label="负责人" width="100" />
        <el-table-column label="优先级" width="90">
          <template #default="{ row }">
            <el-tag size="small" :type="priorityType(row.priority)" effect="plain">{{ priorityLabel(row.priority) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="截止日期" width="115">
          <template #default="{ row }">
            <span :class="{ 'overdue-text': row.overdue }">{{ fmtDate(row.dueDate) }}</span>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag size="small" :type="statusType(row.status)">{{ statusLabel(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="createdBy" label="创建人" width="100" />
        <el-table-column label="更新时间" width="150">
          <template #default="{ row }">{{ fmtTime(row.updatedAt || row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="100" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" size="small" @click.stop="openDetail(row)">详情</el-button>
          </template>
        </el-table-column>
        <template #empty><el-empty description="暂无督办事项" :image-size="60" /></template>
      </el-table>

      <div class="pagination-bar">
        <el-pagination
          v-model:current-page="pageNo"
          :page-size="pageSize"
          :total="total"
          layout="total, prev, pager, next"
          @current-change="load"
        />
      </div>
    </div>

    <!-- 新建/编辑 -->
    <el-dialog v-model="editVisible" :title="editingId ? '编辑督办' : '新建督办'" width="600px" append-to-body>
      <el-form label-width="86px">
        <el-form-item label="标题" required>
          <el-input v-model="form.title" maxlength="200" show-word-limit placeholder="请输入督办标题" />
        </el-form-item>
        <el-form-item label="内容" required>
          <el-input v-model="form.content" type="textarea" :rows="5" maxlength="4000" show-word-limit placeholder="请输入督办内容与要求" />
        </el-form-item>
        <el-form-item label="分类">
          <el-input v-model="form.category" maxlength="50" placeholder="如：经营 / 交付 / 回款 / 风险" />
        </el-form-item>
        <el-form-item label="负责人" required>
          <el-select
            v-model="form.ownerName"
            filterable
            :loading="ownersLoading"
            placeholder="请选择负责人"
            no-data-text="暂无可选负责人"
            style="width: 100%"
          >
            <el-option-group
              v-for="g in ownerGroups"
              :key="g.dept"
              :label="g.label"
            >
              <el-option
                v-for="o in g.options"
                :key="o.value"
                :label="o.label"
                :value="o.name"
              />
            </el-option-group>
            <el-option
              v-if="legacyOwner"
              :label="legacyOwner + '（历史负责人）'"
              :value="legacyOwner"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="优先级">
          <el-select v-model="form.priority" style="width: 100%">
            <el-option label="高" value="HIGH" />
            <el-option label="普通" value="NORMAL" />
            <el-option label="低" value="LOW" />
          </el-select>
        </el-form-item>
        <el-form-item label="截止日期">
          <el-date-picker v-model="form.dueDate" type="date" value-format="YYYY-MM-DD" placeholder="选择截止日期" style="width: 100%" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="editVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保存</el-button>
      </template>
    </el-dialog>

    <!-- 详情 -->
    <el-drawer v-model="detailVisible" title="督办详情" size="620px">
      <template v-if="detail">
        <div class="drawer-section">
          <div class="detail-head">
            <div class="detail-title">{{ detail.title }}</div>
            <div class="flex gap-8 flex-wrap items-center" style="margin-top: 8px">
              <el-tag size="small" :type="statusType(detail.status)">{{ statusLabel(detail.status) }}</el-tag>
              <el-tag size="small" :type="priorityType(detail.priority)" effect="plain">{{ priorityLabel(detail.priority) }}</el-tag>
              <el-tag v-if="detail.overdue" size="small" type="danger" effect="dark">逾期</el-tag>
              <el-tag v-if="detail.category" size="small" effect="plain">{{ detail.category }}</el-tag>
            </div>
          </div>
          <el-descriptions :column="2" border size="small" style="margin-top: 12px">
            <el-descriptions-item label="负责人">{{ detail.ownerName || '—' }}</el-descriptions-item>
            <el-descriptions-item label="截止日期">{{ fmtDate(detail.dueDate) }}</el-descriptions-item>
            <el-descriptions-item label="创建人">{{ detail.createdBy || '—' }}</el-descriptions-item>
            <el-descriptions-item label="创建时间">{{ fmtTime(detail.createdAt) }}</el-descriptions-item>
            <el-descriptions-item v-if="detail.completedAt" label="完成时间" :span="2">{{ fmtTime(detail.completedAt) }}</el-descriptions-item>
          </el-descriptions>
          <div class="pre-wrap detail-content">{{ detail.content }}</div>
        </div>

        <div class="drawer-section">
          <div class="drawer-section__title">状态流转</div>
          <div class="flex gap-8 flex-wrap">
            <el-button
              v-for="s in nextStatuses(detail.status)"
              :key="s.value"
              size="small"
              :type="s.type"
              :loading="acting"
              @click="changeStatus(s.value)"
            >
              {{ s.label }}
            </el-button>
            <el-button size="small" @click="openEdit(detail)">编辑内容</el-button>
          </div>
        </div>

        <div class="drawer-section">
          <div class="drawer-section__title">添加进展</div>
          <el-input
            v-model="logText"
            type="textarea"
            :rows="3"
            maxlength="2000"
            show-word-limit
            placeholder="记录当前进展、沟通结果或下一步计划"
          />
          <div class="flex justify-between items-center" style="margin-top: 8px">
            <el-select v-model="logAction" style="width: 130px" size="small">
              <el-option label="进展记录" value="PROGRESS" />
              <el-option label="备注" value="NOTE" />
              <el-option label="催办" value="FOLLOW_UP" />
            </el-select>
            <el-button type="primary" size="small" :loading="acting" :disabled="!logText.trim()" @click="addLog">提交进展</el-button>
          </div>
        </div>

        <div class="drawer-section">
          <div class="drawer-section__title">督办日志</div>
          <div v-if="!(detail.logs || []).length" class="muted">暂无日志</div>
          <el-timeline v-else>
            <el-timeline-item
              v-for="log in detail.logs"
              :key="log.id"
              :timestamp="fmtTime(log.createdAt)"
              placement="top"
              color="#3b5bdb"
            >
              <div class="log-card">
                <div class="log-card__head">
                  <el-tag size="small" effect="plain">{{ logActionLabel(log.action) }}</el-tag>
                  <span class="muted">{{ log.operatorName || '—' }}</span>
                </div>
                <div class="pre-wrap">{{ log.content }}</div>
              </div>
            </el-timeline-item>
          </el-timeline>
        </div>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Refresh, Plus } from '@element-plus/icons-vue'
import { get, post, put } from '@/api/http'
import { fmtDate, fmtTime } from '@/utils/format'

const loading = ref(false)
const items = ref<any[]>([])
const total = ref(0)
const pageNo = ref(1)
const pageSize = 20
const stats = ref<any>({})
const filters = reactive({ status: '', keyword: '' })

const editVisible = ref(false)
const saving = ref(false)
const editingId = ref<number | null>(null)
const form = reactive({
  title: '',
  content: '',
  category: '',
  ownerName: '',
  priority: 'NORMAL',
  dueDate: '',
})

const detailVisible = ref(false)
const detail = ref<any>(null)
const acting = ref(false)
const logText = ref('')
const logAction = ref('PROGRESS')

const ownerGroups = ref<any[]>([])
const ownersLoading = ref(false)
const originalOwner = ref('')
const legacyOwner = ref('')

const OWNER_SOURCES = [
  { system: 'CRM', dept: 'SALES', label: '销售部' },
  { system: 'TECH', dept: 'TECH', label: '技术部' },
  { system: 'EPC', dept: 'EPC', label: '工程部' },
]

async function loadOwners() {
  ownersLoading.value = true
  try {
    const seen = new Set<string>()
    const groups = await Promise.all(
      OWNER_SOURCES.map(async (src) => {
        try {
          const res = await get<any>('/feedback/targets', { system: src.system })
          const users = res?.users || res?.items || []
          const options: any[] = []
          for (const u of users) {
            const name = String(u.name ?? u.nickname ?? u.realName ?? u.username ?? u.label ?? '').trim()
            if (!name || seen.has(name)) continue
            seen.add(name)
            const role = String(u.role ?? u.roleName ?? u.roleLabel ?? '').trim()
            const extra = String(u.extra ?? '').trim()
            options.push({
              value: `${src.dept}|${name}`,
              name,
              label: name + (role ? `（${role}）` : '') + (extra && extra !== name ? ` · ${extra}` : ''),
            })
          }
          return { dept: src.dept, label: src.label, options }
        } catch {
          return { dept: src.dept, label: src.label, options: [] }
        }
      }),
    )
    ownerGroups.value = groups.filter((g) => g.options.length)
  } finally {
    ownersLoading.value = false
  }
}

function hasOwnerOption(name: string) {
  return ownerGroups.value.some((g) => g.options.some((o: any) => o.name === name))
}

async function load() {
  loading.value = true
  try {
    const res = await get<any>('/dispatches', {
      status: filters.status,
      keyword: filters.keyword,
      page: pageNo.value - 1,
      size: pageSize,
    })
    items.value = res?.items || []
    total.value = res?.total || 0
    stats.value = res?.stats || {}
  } catch (e: any) {
    ElMessage.error(e?.message || '加载督办列表失败')
  } finally {
    loading.value = false
  }
}

function search() {
  pageNo.value = 1
  load()
}

function filterByStatus(status: string) {
  filters.status = status
  search()
}

function openCreate() {
  editingId.value = null
  originalOwner.value = ''
  legacyOwner.value = ''
  form.title = ''
  form.content = ''
  form.category = ''
  form.ownerName = ''
  form.priority = 'NORMAL'
  form.dueDate = ''
  editVisible.value = true
  if (!ownerGroups.value.length) loadOwners()
}

function openEdit(row: any) {
  editingId.value = row.id
  originalOwner.value = row.ownerName || ''
  legacyOwner.value = ''
  form.title = row.title || ''
  form.content = row.content || ''
  form.category = row.category || ''
  form.ownerName = row.ownerName || ''
  form.priority = row.priority || 'NORMAL'
  form.dueDate = row.dueDate || ''
  editVisible.value = true
  loadOwners().then(() => {
    const name = (row.ownerName || '').trim()
    if (name && !hasOwnerOption(name)) legacyOwner.value = name
  })
}

async function save() {
  if (!form.title.trim()) {
    ElMessage.warning('请填写标题')
    return
  }
  if (!form.content.trim()) {
    ElMessage.warning('请填写内容')
    return
  }
  if (!form.ownerName.trim()) {
    ElMessage.warning('请选择负责人')
    return
  }
  const ownerIsLegacy = Boolean(editingId.value && form.ownerName.trim() === originalOwner.value.trim())
  if (!hasOwnerOption(form.ownerName.trim()) && !ownerIsLegacy) {
    ElMessage.warning('请从负责人下拉列表中选择系统中真实存在的人员')
    return
  }
  saving.value = true
  try {
    const payload = {
      title: form.title.trim(),
      content: form.content.trim(),
      category: form.category.trim(),
      ownerName: form.ownerName.trim(),
      priority: form.priority,
      dueDate: form.dueDate || undefined,
    }
    if (editingId.value) {
      await put(`/dispatches/${editingId.value}`, payload)
      ElMessage.success('已保存')
    } else {
      await post('/dispatches', payload)
      ElMessage.success('已创建')
    }
    editVisible.value = false
    await load()
    if (detail.value && detailVisible.value && editingId.value) {
      await loadDetail(detail.value.id)
    }
  } catch (e: any) {
    ElMessage.error(e?.message || '保存失败')
  } finally {
    saving.value = false
  }
}

async function openDetail(row: any) {
  detailVisible.value = true
  detail.value = null
  logText.value = ''
  await loadDetail(row.id)
}

async function loadDetail(id: number) {
  try {
    detail.value = await get(`/dispatches/${id}`)
  } catch (e: any) {
    ElMessage.error(e?.message || '加载详情失败')
  }
}

async function changeStatus(status: string) {
  if (!detail.value) return
  acting.value = true
  try {
    await put(`/dispatches/${detail.value.id}`, { status })
    ElMessage.success('状态已更新')
    await loadDetail(detail.value.id)
    await load()
  } catch (e: any) {
    ElMessage.error(e?.message || '操作失败')
  } finally {
    acting.value = false
  }
}

async function addLog() {
  if (!detail.value) return
  const content = logText.value.trim()
  if (!content) return
  acting.value = true
  try {
    await post(`/dispatches/${detail.value.id}/logs`, { content, action: logAction.value })
    ElMessage.success('进展已记录')
    logText.value = ''
    await loadDetail(detail.value.id)
    await load()
  } catch (e: any) {
    ElMessage.error(e?.message || '提交失败')
  } finally {
    acting.value = false
  }
}

function nextStatuses(status: string) {
  if (status === 'DONE' || status === 'CANCELED') {
    return [
      { value: 'OPEN', label: '重新打开', type: 'primary' as const },
    ]
  }
  const list: Array<{ value: string; label: string; type: any }> = []
  if (status === 'OPEN') {
    list.push({ value: 'IN_PROGRESS', label: '开始处理', type: 'primary' as const })
  }
  list.push({ value: 'DONE', label: '标记完成', type: 'success' as const })
  list.push({ value: 'CANCELED', label: '取消督办', type: 'info' as const })
  return list
}

function statusLabel(s?: string) {
  switch (s) {
    case 'OPEN':
      return '待处理'
    case 'IN_PROGRESS':
      return '进行中'
    case 'DONE':
      return '已完成'
    case 'CANCELED':
      return '已取消'
    default:
      return s || '—'
  }
}
function statusType(s?: string) {
  switch (s) {
    case 'OPEN':
      return 'primary'
    case 'IN_PROGRESS':
      return 'warning'
    case 'DONE':
      return 'success'
    default:
      return 'info'
  }
}
function priorityLabel(p?: string) {
  if (p === 'HIGH') return '高'
  if (p === 'LOW') return '低'
  return '普通'
}
function priorityType(p?: string) {
  if (p === 'HIGH') return 'danger'
  if (p === 'LOW') return 'info'
  return 'primary'
}
function logActionLabel(a?: string) {
  switch (a) {
    case 'PROGRESS':
      return '进展'
    case 'NOTE':
      return '备注'
    case 'FOLLOW_UP':
      return '催办'
    case 'CREATE':
      return '创建'
    case 'STATUS':
      return '状态变更'
    default:
      return a || '记录'
  }
}

onMounted(() => {
  load()
  loadOwners()
})
</script>

<style scoped>
.stats-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
  gap: 12px;
  margin-bottom: 14px;
}
.stat-card {
  background: #fff;
  border-radius: 12px;
  padding: 14px 18px;
  border: 1px solid var(--boss-border);
  border-left: 4px solid #3b5bdb;
  cursor: pointer;
  box-shadow: var(--boss-shadow);
  transition: transform 0.15s;
}
.stat-card:hover {
  transform: translateY(-2px);
}
.stat-card__num {
  font-size: 25px;
  font-weight: 800;
  color: #111827;
  line-height: 1.2;
}
.stat-card__label {
  font-size: 12.5px;
  color: var(--boss-muted);
  margin-top: 3px;
}
.stat-card--blue {
  border-left-color: #3b5bdb;
}
.stat-card--amber {
  border-left-color: #f59e0b;
}
.stat-card--green {
  border-left-color: #10b981;
}
.stat-card--gray {
  border-left-color: #9ca3af;
}
.stat-card--red {
  border-left-color: #ef4444;
}
.stat-card--red .stat-card__num {
  color: #dc2626;
}
.d-title {
  font-weight: 650;
  color: #1f2937;
  margin-bottom: 3px;
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.d-content {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  max-width: 520px;
}
.overdue-text {
  color: #dc2626;
  font-weight: 700;
}
.detail-title {
  font-size: 17px;
  font-weight: 800;
  color: #111827;
}
.detail-content {
  margin-top: 12px;
  background: #f8fafc;
  border-radius: 10px;
  padding: 12px;
  border: 1px solid #eef2f7;
}
.log-card {
  background: #fff;
  border: 1px solid var(--boss-border);
  border-radius: 10px;
  padding: 9px 11px;
}
.log-card__head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 4px;
}
</style>
