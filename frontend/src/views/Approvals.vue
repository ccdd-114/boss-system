<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h2 class="page-head__title">审批中心</h2>
        <p class="page-head__desc">聚合调度台公告审核与三系统出差申请等审批事项</p>
      </div>
      <el-button :loading="loading" :icon="Refresh" @click="load">刷新</el-button>
    </div>

    <div class="card">
      <div class="toolbar">
        <el-radio-group v-model="filters.status" @change="search">
          <el-radio-button value="">全部</el-radio-button>
          <el-radio-button value="PENDING">待审批</el-radio-button>
          <el-radio-button value="APPROVED">已通过</el-radio-button>
          <el-radio-button value="REJECTED">已驳回</el-radio-button>
          <el-radio-button value="CLOSED">已关闭</el-radio-button>
        </el-radio-group>
        <el-select v-model="filters.type" clearable placeholder="全部类型" style="width: 150px" @change="search">
          <el-option label="公告审核" value="ANNOUNCEMENT" />
          <el-option label="出差审批" value="MANAGER_TRAVEL" />
        </el-select>
        <el-select v-model="filters.scope" clearable placeholder="全部来源" style="width: 150px" @change="search">
          <el-option label="调度台公告" value="BOSS" />
          <el-option label="来源系统" value="SOURCE" />
        </el-select>
        <span class="muted">待审批 {{ pendingCount }} 项</span>
      </div>

      <div v-loading="loading">
        <div v-if="!items.length && !loading" class="empty-box">暂无审批事项</div>
        <div v-for="item in items" :key="item.key" class="approval-row">
          <div class="approval-row__main" @click="openDetail(item)">
            <div class="approval-row__head">
              <el-tag size="small" effect="plain" :type="item.type === 'ANNOUNCEMENT' ? 'primary' : 'success'">
                {{ typeLabel(item.type) }}
              </el-tag>
              <span class="approval-row__title">{{ item.title }}</span>
              <el-tag size="small" :type="statusType(item.status)">{{ statusLabel(item.status) }}</el-tag>
            </div>
            <div v-if="item.summary" class="muted approval-row__summary">{{ item.summary }}</div>
            <div class="muted approval-row__meta">
              <span v-if="item.sourceSystem">来源：{{ systemName(item.sourceSystem) }}</span>
              <span v-if="item.applicantName">申请人：{{ item.applicantName }}<template v-if="item.applicantRole">（{{ item.applicantRole }}）</template></span>
              <span>提交：{{ fmtTime(item.createdAt) }}</span>
              <span v-if="item.decidedBy">审批人：{{ item.decidedBy }} · {{ fmtTime(item.decidedAt) }}</span>
            </div>
            <div v-if="item.decisionComment" class="muted">审批意见：{{ item.decisionComment }}</div>
          </div>
          <div class="approval-row__actions">
            <el-button size="small" @click="openDetail(item)">详情</el-button>
            <template v-if="isBoss && item.status === 'PENDING'">
              <el-button size="small" type="success" :loading="acting === item.key" @click="decide(item, 'APPROVE')">通过</el-button>
              <el-button size="small" type="danger" :loading="acting === item.key" @click="decide(item, 'REJECT')">驳回</el-button>
            </template>
          </div>
        </div>
      </div>
    </div>

    <el-drawer v-model="detailVisible" title="审批详情" size="560px">
      <template v-if="detail">
        <div class="drawer-section">
          <div class="drawer-section__title">{{ detail.title }}</div>
          <div class="flex gap-8 flex-wrap items-center" style="margin-bottom: 10px">
            <el-tag size="small" effect="plain">{{ typeLabel(detail.type) }}</el-tag>
            <el-tag size="small" :type="statusType(detail.status)">{{ statusLabel(detail.status) }}</el-tag>
            <el-tag v-if="detail.sourceSystem" size="small" effect="plain">{{ systemName(detail.sourceSystem) }}</el-tag>
          </div>
          <el-descriptions :column="1" border size="small">
            <el-descriptions-item label="申请人">{{ detail.applicantName || '—' }}<template v-if="detail.applicantRole">（{{ detail.applicantRole }}）</template></el-descriptions-item>
            <el-descriptions-item label="提交时间">{{ fmtTime(detail.createdAt) }}</el-descriptions-item>
            <el-descriptions-item v-if="detail.decidedBy" label="审批人">{{ detail.decidedBy }} · {{ fmtTime(detail.decidedAt) }}</el-descriptions-item>
            <el-descriptions-item v-if="detail.decisionComment" label="审批意见">{{ detail.decisionComment }}</el-descriptions-item>
          </el-descriptions>
        </div>

        <div class="drawer-section">
          <div class="drawer-section__title">申请内容</div>
          <el-descriptions :column="1" border size="small">
            <el-descriptions-item v-for="(v, k) in detailFields" :key="k" :label="fieldLabel(k)">
              <div class="pre-wrap">{{ formatValue(v) }}</div>
            </el-descriptions-item>
          </el-descriptions>
          <div v-if="!detailFields.length" class="muted">无详细内容</div>
        </div>

        <div v-if="isBoss && detail.status === 'PENDING'" class="drawer-actions">
          <el-button type="danger" plain :loading="acting === detail.key" @click="decide(detail, 'REJECT')">驳回</el-button>
          <el-button type="success" :loading="acting === detail.key" @click="decide(detail, 'APPROVE')">通过</el-button>
        </div>
        <div v-else-if="!isBoss && detail.status === 'PENDING'" class="muted" style="text-align: center; padding: 8px">
          仅总经理账号可执行审批操作
        </div>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'
import { get, post } from '@/api/http'
import { useAuthStore } from '@/store/auth'
import { fmtTime, systemName } from '@/utils/format'

const auth = useAuthStore()
const isBoss = computed(() => auth.isBoss)

const loading = ref(false)
const items = ref<any[]>([])
const pendingCount = ref(0)
const acting = ref('')
const filters = reactive({ status: 'PENDING', type: '', scope: '' })

const detailVisible = ref(false)
const detail = ref<any>(null)

const FIELD_LABELS: Record<string, string> = {
  announcementId: '公告ID',
  title: '标题',
  content: '正文',
  category: '分类',
  categoryLabel: '分类',
  publisherName: '发布人',
  version: '版本',
  id: '编号',
  applyNo: '申请单号',
  reportNo: '报告编号',
  sourceType: '来源类型',
  projectNo: '项目编号',
  projectName: '项目名称',
  applicantName: '申请人',
  approverName: '审批人',
  tripType: '出差类型',
  destination: '目的地',
  purpose: '事由',
  startDate: '开始日期',
  endDate: '结束日期',
  startAt: '开始时间',
  endAt: '结束时间',
  startTime: '开始时间',
  endTime: '结束时间',
  durationHours: '时长（小时）',
  participants: '参与人',
  customerName: '客户',
  opportunityName: '商机',
  submittedAt: '提交时间',
  submitAt: '提交时间',
  status: '状态',
}

const detailFields = computed(() => {
  const d = detail.value?.detail
  if (!d || typeof d !== 'object') return []
  return Object.entries(d).filter(([, v]) => v !== null && v !== undefined && v !== '')
})

function fieldLabel(k: string) {
  return FIELD_LABELS[k] || k
}

function formatValue(v: any) {
  if (v === null || v === undefined || v === '') return '—'
  if (typeof v === 'object') return JSON.stringify(v)
  if (typeof v === 'boolean') return v ? '是' : '否'
  return String(v)
}

async function load() {
  loading.value = true
  try {
    const res = await get<any>('/approvals', {
      status: filters.status,
      type: filters.type,
      scope: filters.scope,
    })
    items.value = res?.items || []
    pendingCount.value = res?.pendingCount ?? 0
  } catch (e: any) {
    ElMessage.error(e?.message || '加载审批列表失败')
  } finally {
    loading.value = false
  }
}

function search() {
  load()
}

function openDetail(item: any) {
  detail.value = item
  detailVisible.value = true
}

async function decide(item: any, decision: 'APPROVE' | 'REJECT') {
  let comment = ''
  if (decision === 'REJECT') {
    try {
      const res = await ElMessageBox.prompt('请输入驳回原因（必填）', '驳回审批', {
        confirmButtonText: '确认驳回',
        cancelButtonText: '取消',
        inputType: 'textarea',
        inputPlaceholder: '请填写驳回原因',
        inputValidator: (v) => (v && v.trim() ? true : '驳回时请填写原因'),
      })
      comment = (res as any).value.trim()
    } catch {
      return
    }
  } else {
    try {
      const res = await ElMessageBox.prompt('审批意见（可选）', '通过审批', {
        confirmButtonText: '确认通过',
        cancelButtonText: '取消',
        inputPlaceholder: '可填写审批意见',
      })
      comment = ((res as any).value || '').trim()
    } catch {
      return
    }
  }
  acting.value = item.key
  try {
    await post(`/approvals/${encodeURIComponent(item.key)}/decide`, { decision, comment })
    ElMessage.success(decision === 'APPROVE' ? '已通过' : '已驳回')
    detailVisible.value = false
    await load()
  } catch (e: any) {
    ElMessage.error(e?.message || '操作失败')
  } finally {
    acting.value = ''
  }
}

function typeLabel(t?: string) {
  if (t === 'ANNOUNCEMENT') return '公告审核'
  if (t === 'MANAGER_TRAVEL') return '出差审批'
  return t || '审批'
}
function statusLabel(s?: string) {
  switch (s) {
    case 'PENDING':
      return '待审批'
    case 'APPROVED':
      return '已通过'
    case 'REJECTED':
      return '已驳回'
    case 'CLOSED':
      return '已关闭'
    default:
      return s || '—'
  }
}
function statusType(s?: string) {
  switch (s) {
    case 'PENDING':
      return 'warning'
    case 'APPROVED':
      return 'success'
    case 'REJECTED':
      return 'danger'
    default:
      return 'info'
  }
}

onMounted(load)
</script>

<style scoped>
.empty-box {
  padding: 40px 0;
  text-align: center;
  color: #9ca3af;
}
.approval-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  padding: 14px 6px;
  border-bottom: 1px solid #f1f5f9;
}
.approval-row:last-child {
  border-bottom: none;
}
.approval-row__main {
  flex: 1;
  min-width: 0;
  cursor: pointer;
}
.approval-row__head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 5px;
}
.approval-row__title {
  font-size: 14.5px;
  font-weight: 700;
  color: #1f2937;
}
.approval-row__summary {
  margin-bottom: 5px;
  line-height: 1.5;
  word-break: break-word;
}
.approval-row__meta {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 16px;
  font-size: 12.5px;
}
.approval-row__actions {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
  flex: none;
}
.drawer-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  padding: 12px;
  background: #fff;
  border-radius: 12px;
  border: 1px solid var(--boss-border);
}
@media (max-width: 700px) {
  .approval-row {
    flex-direction: column;
    align-items: stretch;
  }
  .approval-row__actions {
    justify-content: flex-end;
  }
}
</style>
