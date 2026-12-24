<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h2 class="page-head__title">系统设置</h2>
        <p class="page-head__desc">风险预警阈值、系统接入管理、数据同步与审计日志</p>
      </div>
    </div>

    <div class="card">
      <el-tabs v-model="activeTab" @tab-change="onTabChange">
        <!-- 阈值设置 -->
        <el-tab-pane label="风险阈值" name="thresholds">
          <div class="threshold-desc muted">
            以下阈值用于三系统风险预警判定，保存后下次同步生效，默认值可按公司管理口径调整。
          </div>
          <el-form v-loading="thresholdLoading" label-width="190px" class="threshold-form">
            <el-form-item v-for="f in thresholdFields" :key="f.key" :label="f.label">
              <el-input-number v-model="thresholds[f.key]" :min="0" :max="100000" :step="1" style="width: 180px" />
              <span class="unit">{{ f.unit }}</span>
              <span class="muted field-desc">{{ f.desc }}</span>
            </el-form-item>
            <el-form-item>
              <el-button type="primary" :loading="thresholdSaving" @click="saveThresholds">保存阈值</el-button>
              <el-button @click="loadThresholds">重置</el-button>
            </el-form-item>
          </el-form>
        </el-tab-pane>

        <!-- 系统管理 -->
        <el-tab-pane label="系统管理" name="systems">
          <div v-loading="systemsLoading" class="sys-grid">
            <div v-for="s in systems" :key="s.systemCode" class="sys-card" :class="{ 'sys-card--disabled': !isEnabled(s) }">
              <div class="sys-card__head">
                <div class="sys-card__ident">
                  <div class="sys-card__logo" :style="{ background: s.color || systemColor(s.systemCode) }">
                    {{ (s.shortName || s.systemName || s.systemCode || '?').slice(0, 1) }}
                  </div>
                  <div>
                    <div class="sys-card__name">{{ s.systemName }}</div>
                    <div class="muted">{{ s.systemCode }} · {{ s.shortName || '' }}</div>
                  </div>
                </div>
                <el-switch :model-value="isEnabled(s)" @change="(v) => toggleSystem(s, v)" />
              </div>
              <div class="muted sys-card__desc">{{ s.description || '暂无描述' }}</div>
              <div class="sys-card__meta">
                <el-tag size="small" :type="s.healthStatus === 'UP' ? 'success' : 'info'" effect="plain">
                  {{ s.healthStatus === 'UP' ? '运行正常' : s.healthStatus || '未检测' }}
                </el-tag>
                <span class="muted">同步：{{ fmtTime(s.lastSyncAt) }}</span>
              </div>
              <div class="sys-card__foot">
                <span class="muted">入口：{{ s.entryPath || '—' }}</span>
                <el-button link type="primary" size="small" @click="openSystemEdit(s)">编辑配置</el-button>
              </div>
            </div>
          </div>
        </el-tab-pane>

        <!-- 同步状态 -->
        <el-tab-pane label="数据同步" name="sync">
          <div class="sync-head">
            <div>
              <div class="sync-status">
                <span class="sync-dot" :class="{ 'sync-dot--on': syncStatus.running }" />
                {{ syncStatus.running ? '同步进行中…' : syncStatus.syncEnabled ? '自动同步已开启' : '自动同步已关闭' }}
              </div>
              <div class="muted" style="margin-top: 4px">
                上次同步：{{ fmtTime(syncStatus.lastRunAt) }} · 结果：{{ syncStatus.lastRunResult || '—' }}
                <span v-if="syncStatus.lastRunMessage"> · {{ syncStatus.lastRunMessage }}</span>
                <span v-if="syncStatus.intervalMs"> · 间隔 {{ Math.round(syncStatus.intervalMs / 1000) }} 秒</span>
              </div>
            </div>
            <div class="flex gap-8">
              <el-button :loading="syncLoading" @click="loadSync">刷新状态</el-button>
              <el-button type="primary" :loading="syncRunning" @click="runSync">立即同步</el-button>
            </div>
          </div>
          <el-table :data="systems" border style="margin-top: 14px">
            <el-table-column prop="systemCode" label="系统" width="90" />
            <el-table-column prop="systemName" label="系统名称" width="130" />
            <el-table-column label="健康状态" width="110">
              <template #default="{ row }">
                <el-tag size="small" :type="row.healthStatus === 'UP' ? 'success' : 'info'">{{ row.healthStatus || '—' }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="最近同步" width="150">
              <template #default="{ row }">{{ fmtTime(row.lastSyncAt) }}</template>
            </el-table-column>
            <el-table-column label="同步结果" width="110">
              <template #default="{ row }">
                <el-tag v-if="row.lastSyncResult" size="small" :type="row.lastSyncResult === 'SUCCESS' || row.lastSyncResult === 'OK' ? 'success' : 'danger'" effect="plain">
                  {{ row.lastSyncResult }}
                </el-tag>
                <span v-else class="muted">—</span>
              </template>
            </el-table-column>
            <el-table-column prop="lastSyncMessage" label="说明" min-width="200" show-overflow-tooltip />
            <el-table-column label="单个同步" width="110" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" size="small" :disabled="!isEnabled(row)" :loading="refreshingCode === row.systemCode" @click="refreshSystem(row)">
                  同步
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </el-tab-pane>

        <!-- 审计日志 -->
        <el-tab-pane label="审计日志" name="audit">
          <div class="toolbar">
            <el-button :loading="auditLoading" :icon="Refresh" @click="loadAudit">刷新</el-button>
            <span class="muted">最近 200 条操作记录</span>
          </div>
          <el-table v-loading="auditLoading" :data="audit" border size="small">
            <el-table-column label="时间" width="160">
              <template #default="{ row }">{{ fmtTime(row.createdAt) }}</template>
            </el-table-column>
            <el-table-column prop="actor" label="操作人" width="120" />
            <el-table-column prop="action" label="动作" width="150" />
            <el-table-column label="对象" width="160">
              <template #default="{ row }">{{ row.targetType }} {{ row.targetId || '' }}</template>
            </el-table-column>
            <el-table-column prop="detail" label="详情" min-width="260" show-overflow-tooltip />
            <template #empty><el-empty description="暂无审计日志" :image-size="60" /></template>
          </el-table>
        </el-tab-pane>
      </el-tabs>
    </div>

    <el-dialog v-model="sysEditVisible" title="编辑系统配置" width="520px" append-to-body>
      <el-form label-width="90px">
        <el-form-item label="系统编码">
          <el-input :model-value="sysForm.systemCode" disabled />
        </el-form-item>
        <el-form-item label="系统名称">
          <el-input v-model="sysForm.systemName" maxlength="50" />
        </el-form-item>
        <el-form-item label="描述">
          <el-input v-model="sysForm.description" type="textarea" :rows="3" maxlength="200" />
        </el-form-item>
        <el-form-item label="入口路径">
          <el-input v-model="sysForm.entryPath" placeholder="如 /admin-api 或 /eng/" />
        </el-form-item>
        <el-form-item label="启用状态">
          <el-switch v-model="sysForm.enabled" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="sysEditVisible = false">取消</el-button>
        <el-button type="primary" :loading="sysSaving" @click="saveSystem">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'
import { get, post, put } from '@/api/http'
import { fmtTime, systemColor } from '@/utils/format'

const activeTab = ref('thresholds')

const thresholdFields = [
  { key: 'opportunityStallDays', label: '商机停滞天数', unit: '天', desc: '商机超过该天数无推进动作即预警' },
  { key: 'paymentOverdueDays', label: '回款逾期天数', unit: '天', desc: '应收款超过约定日期该天数即预警' },
  { key: 'milestoneLateDays', label: '里程碑延期天数', unit: '天', desc: '项目节点超过计划日期该天数即预警' },
  { key: 'costOverBudgetPct', label: '成本超支比例', unit: '%', desc: '项目成本超出预算该比例即预警' },
  { key: 'slaOverdueHours', label: '工单 SLA 超时', unit: '小时', desc: '技术工单超过 SLA 该小时数即预警' },
  { key: 'approvalPendingHours', label: '审批待处理超时', unit: '小时', desc: '审批超过该小时未处理即预警' },
  { key: 'feedbackUnrepliedHours', label: '留言未回复超时', unit: '小时', desc: '留言超过该小时未回复即预警' },
  { key: 'warningCount', label: '预警数量上限', unit: '条', desc: '风险预警展示数量阈值' },
]
const thresholds = reactive<Record<string, number>>({})
const thresholdLoading = ref(false)
const thresholdSaving = ref(false)

const systems = ref<any[]>([])
const systemsLoading = ref(false)
const sysEditVisible = ref(false)
const sysSaving = ref(false)
const sysForm = reactive<any>({ systemCode: '', systemName: '', description: '', entryPath: '', enabled: false })

const syncStatus = ref<any>({})
const syncLoading = ref(false)
const syncRunning = ref(false)
const refreshingCode = ref('')

const audit = ref<any[]>([])
const auditLoading = ref(false)

function isEnabled(s: any) {
  return s.enabled === 1 || s.enabled === true
}

async function loadThresholds() {
  thresholdLoading.value = true
  try {
    const res = await get<any>('/settings/thresholds')
    thresholdFields.forEach((f) => {
      thresholds[f.key] = Number(res?.[f.key] ?? 0)
    })
  } catch (e: any) {
    ElMessage.error(e?.message || '加载阈值失败')
  } finally {
    thresholdLoading.value = false
  }
}

async function saveThresholds() {
  thresholdSaving.value = true
  try {
    await put('/settings/thresholds', { ...thresholds })
    ElMessage.success('阈值已保存')
  } catch (e: any) {
    ElMessage.error(e?.message || '保存失败')
  } finally {
    thresholdSaving.value = false
  }
}

async function loadSystems() {
  systemsLoading.value = true
  try {
    const res = await get<any>('/settings/systems')
    systems.value = res?.items || []
  } catch (e: any) {
    ElMessage.error(e?.message || '加载系统失败')
  } finally {
    systemsLoading.value = false
  }
}

async function updateSystem(s: any, patch: any) {
  await put(`/settings/systems/${s.systemCode}`, {
    systemName: s.systemName,
    description: s.description,
    entryPath: s.entryPath,
    enabled: isEnabled(s) ? 1 : 0,
    ...patch,
  })
}

async function toggleSystem(s: any, val: any) {
  try {
    await updateSystem(s, { enabled: val ? 1 : 0 })
    s.enabled = val ? 1 : 0
    ElMessage.success(val ? '已启用' : '已停用')
  } catch (e: any) {
    ElMessage.error(e?.message || '操作失败')
  }
}

function openSystemEdit(s: any) {
  sysForm.systemCode = s.systemCode
  sysForm.systemName = s.systemName || ''
  sysForm.description = s.description || ''
  sysForm.entryPath = s.entryPath || ''
  sysForm.enabled = isEnabled(s)
  sysEditVisible.value = true
}

async function saveSystem() {
  sysSaving.value = true
  try {
    await put(`/settings/systems/${sysForm.systemCode}`, {
      systemName: sysForm.systemName,
      description: sysForm.description,
      entryPath: sysForm.entryPath,
      enabled: sysForm.enabled ? 1 : 0,
    })
    ElMessage.success('已保存')
    sysEditVisible.value = false
    await loadSystems()
  } catch (e: any) {
    ElMessage.error(e?.message || '保存失败')
  } finally {
    sysSaving.value = false
  }
}

async function loadSync() {
  syncLoading.value = true
  try {
    syncStatus.value = (await get('/settings/sync/status')) || {}
    await loadSystems()
  } catch (e: any) {
    ElMessage.error(e?.message || '加载同步状态失败')
  } finally {
    syncLoading.value = false
  }
}

async function runSync() {
  syncRunning.value = true
  try {
    await post('/settings/sync/run')
    ElMessage.success('已触发全量同步')
    setTimeout(loadSync, 1500)
  } catch (e: any) {
    ElMessage.error(e?.message || '同步失败')
  } finally {
    syncRunning.value = false
  }
}

async function refreshSystem(row: any) {
  refreshingCode.value = row.systemCode
  try {
    await post(`/systems/${row.systemCode}/refresh`)
    ElMessage.success('已触发同步')
    setTimeout(loadSync, 1200)
  } catch (e: any) {
    ElMessage.error(e?.message || '同步失败')
  } finally {
    refreshingCode.value = ''
  }
}

async function loadAudit() {
  auditLoading.value = true
  try {
    const res = await get<any>('/settings/audit', { limit: 200 })
    audit.value = res?.items || []
  } catch (e: any) {
    ElMessage.error(e?.message || '加载审计日志失败')
  } finally {
    auditLoading.value = false
  }
}

function onTabChange(name: any) {
  if (name === 'thresholds') loadThresholds()
  else if (name === 'systems') loadSystems()
  else if (name === 'sync') loadSync()
  else if (name === 'audit') loadAudit()
}

onMounted(() => {
  loadThresholds()
  loadSystems()
  loadSync()
})
</script>

<style scoped>
.threshold-desc {
  margin-bottom: 16px;
  line-height: 1.6;
}
.threshold-form {
  max-width: 760px;
}
.unit {
  margin-left: 8px;
  font-size: 13px;
  color: #4b5563;
  width: 34px;
}
.field-desc {
  margin-left: 14px;
  font-size: 12.5px;
}
.sys-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(300px, 1fr));
  gap: 14px;
}
.sys-card {
  border: 1px solid var(--boss-border);
  border-radius: 12px;
  padding: 14px 16px;
  background: #fff;
  transition: all 0.15s;
}
.sys-card--disabled {
  background: #f9fafb;
  opacity: 0.82;
}
.sys-card__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 10px;
}
.sys-card__ident {
  display: flex;
  align-items: center;
  gap: 10px;
}
.sys-card__logo {
  width: 38px;
  height: 38px;
  border-radius: 10px;
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  font-weight: 800;
  font-size: 16px;
  flex: none;
}
.sys-card__name {
  font-size: 14.5px;
  font-weight: 700;
  color: #111827;
}
.sys-card__desc {
  line-height: 1.5;
  min-height: 38px;
  margin-bottom: 10px;
}
.sys-card__meta {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
  font-size: 12px;
}
.sys-card__foot {
  display: flex;
  justify-content: space-between;
  align-items: center;
  border-top: 1px dashed var(--boss-border);
  padding-top: 8px;
  font-size: 12px;
}
.sync-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding: 14px 16px;
  background: #f8fafc;
  border-radius: 12px;
  border: 1px solid var(--boss-border);
}
.sync-status {
  font-size: 15px;
  font-weight: 700;
  display: flex;
  align-items: center;
  gap: 8px;
}
.sync-dot {
  width: 9px;
  height: 9px;
  border-radius: 50%;
  background: #9ca3af;
}
.sync-dot--on {
  background: #10b981;
  box-shadow: 0 0 0 4px rgba(16, 185, 129, 0.2);
  animation: pulse 1.2s infinite;
}
@keyframes pulse {
  50% {
    opacity: 0.5;
  }
}
</style>
