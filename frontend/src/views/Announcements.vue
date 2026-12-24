<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h2 class="page-head__title">公告中心</h2>
        <p class="page-head__desc">总经理与部门负责人发布公告，审核后统一下发至销售、技术、工程系统并统计阅读情况</p>
      </div>
      <div class="flex gap-8">
        <el-button :loading="loading" :icon="Refresh" @click="load">刷新</el-button>
        <el-button type="primary" :icon="Plus" @click="openCreate">发布公告</el-button>
      </div>
    </div>

    <div class="card">
      <div class="toolbar">
        <el-select v-model="filters.status" clearable placeholder="全部状态" style="width: 140px" @change="search">
          <el-option label="已发布" value="PUBLISHED" />
          <el-option label="待审核" value="PENDING_REVIEW" />
          <el-option label="已驳回" value="REJECTED" />
          <el-option label="已下架" value="OFFLINE" />
        </el-select>
        <el-select v-model="filters.origin" clearable placeholder="全部来源" style="width: 140px" @change="search">
          <el-option label="调度台" value="BOSS" />
          <el-option label="销售 CRM" value="CRM" />
          <el-option label="技术支持" value="TECH" />
          <el-option label="工程管理" value="EPC" />
        </el-select>
        <el-input v-model="filters.keyword" clearable placeholder="搜索标题/内容" style="width: 220px" @keyup.enter="search" @clear="search" />
        <el-button type="primary" @click="search">查询</el-button>
      </div>

      <el-table v-loading="loading" :data="items" border @row-click="openDetail">
        <el-table-column label="公告" min-width="280">
          <template #default="{ row }">
            <div class="ann-title">{{ row.title }}</div>
            <div class="muted ann-summary">{{ row.content }}</div>
          </template>
        </el-table-column>
        <el-table-column label="分类" width="105">
          <template #default="{ row }">
            <el-tag size="small" :type="announcementCategoryType(row.category)" effect="plain">
              {{ announcementCategoryLabel(row.category) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="100">
          <template #default="{ row }">
            <el-tag size="small" :type="announcementStatusType(row.status)">
              {{ announcementStatusLabel(row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="来源" width="105">
          <template #default="{ row }">
            <el-tag size="small" effect="plain" :color="systemColor(row.originSystem)" style="color: #fff; border: none">
              {{ originLabel(row.originSystem) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="发布/提交人" width="130">
          <template #default="{ row }">
            <div>{{ row.publisherName || row.submittedByName || '—' }}</div>
            <div v-if="row.submittedByName && row.publisherName && row.submittedByName !== row.publisherName" class="muted">
              提交：{{ row.submittedByName }}
            </div>
          </template>
        </el-table-column>
        <el-table-column label="阅读" width="110">
          <template #default="{ row }">
            <span v-if="row.totalUsers">{{ readCount(row) }}/{{ row.totalUsers }}</span>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column label="时间" width="150">
          <template #default="{ row }">{{ fmtTime(row.publishedAt || row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="110" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" size="small" @click.stop="openDetail(row)">查看</el-button>
          </template>
        </el-table-column>
        <template #empty><el-empty description="暂无公告" :image-size="60" /></template>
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

    <!-- 新建公告 -->
    <el-dialog v-model="createVisible" title="发布公告" width="680px" append-to-body>
      <el-form label-width="86px">
        <el-form-item label="标题" required>
          <el-input v-model="form.title" maxlength="200" show-word-limit placeholder="请输入公告标题" />
        </el-form-item>
        <el-form-item label="分类" required>
          <el-select v-model="form.category" style="width: 100%">
            <el-option label="公司公告" value="COMPANY" />
            <el-option label="系统通知" value="SYSTEM" />
            <el-option label="业务提醒" value="BUSINESS" />
            <el-option label="紧急通知" value="URGENT" />
          </el-select>
        </el-form-item>
        <el-form-item label="图片">
          <div style="width: 100%">
            <div class="img-strip">
              <div v-for="(img, i) in form.images" :key="i" class="img-tile">
                <img :src="img.dataUrl" alt="" />
                <button type="button" class="img-remove" @click="form.images.splice(i, 1)">×</button>
              </div>
              <button v-if="form.images.length < 5" type="button" class="img-add" @click="fileInput?.click()">＋ 上传</button>
            </div>
            <input ref="fileInput" type="file" accept="image/*" multiple style="display: none" @change="onFiles" />
            <div class="muted" style="margin-top: 6px">最多 5 张，单张不超过 10MB（已选 {{ form.images.length }}/5）</div>
          </div>
        </el-form-item>
        <el-form-item label="正文" required>
          <el-input
            v-model="form.content"
            type="textarea"
            :rows="10"
            maxlength="20000"
            show-word-limit
            placeholder="请输入公告正文，支持换行"
          />
        </el-form-item>
        <el-form-item v-if="auth.isBoss" label="发布方式">
          <el-checkbox v-model="form.submitForReview">先提交审核（不直接发布）</el-checkbox>
          <div class="muted" style="width: 100%">
            不勾选将由总经理直接发布并同步到三系统；勾选后进入待审核状态
          </div>
        </el-form-item>
        <el-form-item v-else label="发布方式">
          <el-tag type="warning">保存后进入待总经理审核，审核通过后自动下发三系统</el-tag>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="save">提交</el-button>
      </template>
    </el-dialog>

    <!-- 详情 -->
    <el-drawer v-model="detailVisible" title="公告详情" size="640px">
      <template v-if="detail">
        <div class="drawer-section">
          <div class="detail-head">
            <div class="detail-title">{{ detail.title }}</div>
            <div class="flex gap-8 flex-wrap items-center">
              <el-tag size="small" :type="announcementCategoryType(detail.category)" effect="plain">
                {{ announcementCategoryLabel(detail.category) }}
              </el-tag>
              <el-tag size="small" :type="announcementStatusType(detail.status)">{{ announcementStatusLabel(detail.status) }}</el-tag>
              <el-tag size="small" effect="plain" :color="systemColor(detail.originSystem)" style="color: #fff; border: none">
                来源：{{ originLabel(detail.originSystem) }}
              </el-tag>
            </div>
          </div>
          <el-descriptions :column="2" border size="small" style="margin-top: 12px">
            <el-descriptions-item label="发布人">{{ detail.publisherName || '—' }}</el-descriptions-item>
            <el-descriptions-item label="提交人">{{ detail.submittedByName || '—' }}</el-descriptions-item>
            <el-descriptions-item label="创建时间">{{ fmtTime(detail.createdAt) }}</el-descriptions-item>
            <el-descriptions-item label="发布时间">{{ fmtTime(detail.publishedAt) }}</el-descriptions-item>
            <el-descriptions-item v-if="detail.offlineAt" label="下架时间">{{ fmtTime(detail.offlineAt) }}</el-descriptions-item>
            <el-descriptions-item v-if="detail.reviewComment" label="审核意见" :span="2">{{ detail.reviewComment }}</el-descriptions-item>
          </el-descriptions>
        </div>

        <div class="drawer-section">
          <div class="drawer-section__title">正文内容</div>
          <div class="pre-wrap detail-content">{{ detail.content }}</div>
          <div v-if="(detail.images || []).length" class="detail-images">
            <el-image
              v-for="img in detail.images"
              :key="img.id || img.url"
              :src="img.url"
              :preview-src-list="(detail.images || []).map((x) => x.url)"
              fit="cover"
              class="detail-img"
              preview-teleported
            />
          </div>
        </div>

        <div class="drawer-section">
          <div class="drawer-section__title">阅读统计</div>
          <div class="stat-row">
            <div class="stat-box">
              <div class="stat-box__num">{{ localReadCountText }}</div>
              <div class="stat-box__label">阅读人数</div>
            </div>
            <div class="stat-box">
              <div class="stat-box__num">{{ detail.totalUsers ?? '—' }}</div>
              <div class="stat-box__label">目标用户数</div>
            </div>
            <div class="stat-box">
              <div class="stat-box__num">{{ readPercent }}</div>
              <div class="stat-box__label">阅读率</div>
            </div>
          </div>
        </div>

        <div v-if="(detail.deliveries || []).length" class="drawer-section">
          <div class="drawer-section__title">下发状态</div>
          <div v-for="d in detail.deliveries" :key="d.targetSystem" class="delivery-row">
            <div class="delivery-row__main">
              <el-tag size="small" effect="plain" :color="systemColor(d.targetSystem)" style="color: #fff; border: none">
                {{ systemName(d.targetSystem) }}
              </el-tag>
              <el-tag size="small" :type="d.status === 'PUSHED' ? 'success' : 'danger'">
                {{ d.status === 'PUSHED' ? '已推送' : '推送失败' }}
              </el-tag>
              <span v-if="d.remoteId" class="muted">远端ID：{{ d.remoteId }}</span>
              <span class="muted">{{ fmtTime(d.pushedAt) }}</span>
            </div>
            <div v-if="d.error" class="muted delivery-error">{{ d.error }}</div>
            <div v-if="d.totalUsers" class="muted">阅读：{{ d.readCount ?? 0 }}/{{ d.totalUsers }}</div>
          </div>
        </div>

        <div class="drawer-actions">
          <template v-if="auth.isBoss && detail.status === 'PENDING_REVIEW'">
            <el-button type="danger" plain :loading="acting" @click="approveOrReject(false)">驳回</el-button>
            <el-button type="success" :loading="acting" @click="approveOrReject(true)">审核通过并发布</el-button>
          </template>
          <template v-if="auth.isBoss && detail.status === 'PUBLISHED'">
            <el-button type="warning" plain :loading="acting" @click="offline">下架公告</el-button>
            <el-button :loading="acting" @click="repush">重新推送</el-button>
          </template>
          <template v-if="auth.isBoss && detail.status === 'OFFLINE'">
            <el-button :loading="acting" @click="repush">重新推送</el-button>
          </template>
        </div>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh, Plus } from '@element-plus/icons-vue'
import { get, post } from '@/api/http'
import { useAuthStore } from '@/store/auth'
import {
  announcementCategoryLabel,
  announcementCategoryType,
  announcementStatusLabel,
  announcementStatusType,
  fmtTime,
  systemColor,
  systemName,
} from '@/utils/format'

const auth = useAuthStore()
const loading = ref(false)
const items = ref<any[]>([])
const total = ref(0)
const pageNo = ref(1)
const pageSize = 20
const filters = reactive({ status: '', origin: '', keyword: '' })

const createVisible = ref(false)
const saving = ref(false)
const fileInput = ref<HTMLInputElement | null>(null)
const form = reactive({
  title: '',
  category: 'COMPANY',
  content: '',
  submitForReview: false,
  images: [] as Array<{ fileName: string; contentType: string; dataUrl: string }>,
})

const detailVisible = ref(false)
const detail = ref<any>(null)
const acting = ref(false)

const localReadCountText = computed(() => detail.value?.localReadCount ?? detail.value?.readCount ?? 0)
const readPercent = computed(() => {
  const d = detail.value
  if (!d) return '—'
  const count = Number(d.totalUsers || 0)
  if (!count) return '—'
  const read = Number(d.localReadCount ?? d.readCount ?? 0)
  return Math.min(100, Math.round((read / count) * 100)) + '%'
})

function readCount(row: any) {
  return row.localReadCount ?? row.readCount ?? 0
}

function originLabel(o?: string) {
  if (!o) return '—'
  return o === 'BOSS' ? '调度台' : systemName(o)
}

async function load() {
  loading.value = true
  try {
    const res = await get<any>('/announcements', {
      status: filters.status,
      origin: filters.origin,
      keyword: filters.keyword,
      page: pageNo.value - 1,
      size: pageSize,
    })
    items.value = res?.items || []
    total.value = res?.total || 0
  } catch (e: any) {
    ElMessage.error(e?.message || '加载公告失败')
  } finally {
    loading.value = false
  }
}

function search() {
  pageNo.value = 1
  load()
}

function openCreate() {
  form.title = ''
  form.category = 'COMPANY'
  form.content = ''
  form.submitForReview = false
  form.images = []
  createVisible.value = true
}

function onFiles(e: Event) {
  const input = e.target as HTMLInputElement
  const files = Array.from(input.files || [])
  input.value = ''
  for (const file of files) {
    if (form.images.length >= 5) {
      ElMessage.warning('最多上传 5 张图片')
      break
    }
    if (!file.type.startsWith('image/')) {
      ElMessage.warning('仅支持图片文件')
      continue
    }
    if (file.size > 10 * 1024 * 1024) {
      ElMessage.warning(`图片 ${file.name} 超过 10MB`)
      continue
    }
    const reader = new FileReader()
    reader.onload = () => {
      if (form.images.length < 5) {
        form.images.push({ fileName: file.name, contentType: file.type, dataUrl: String(reader.result) })
      }
    }
    reader.readAsDataURL(file)
  }
}

async function save() {
  if (!form.title.trim()) {
    ElMessage.warning('请填写标题')
    return
  }
  if (!form.content.trim()) {
    ElMessage.warning('请填写正文')
    return
  }
  saving.value = true
  try {
    const payload: any = {
      title: form.title.trim(),
      content: form.content,
      category: form.category,
      submitForReview: auth.isBoss ? form.submitForReview : true,
      images: form.images.map((i) => ({ fileName: i.fileName, contentType: i.contentType, dataUrl: i.dataUrl })),
    }
    const saved = await post<any>('/announcements', payload)
    if (saved?.status === 'PUBLISHED') ElMessage.success('公告已发布并下发')
    else ElMessage.success('公告已提交，等待审核')
    createVisible.value = false
    await load()
    if (saved?.id) {
      await loadDetail(saved.id)
      detailVisible.value = true
    }
  } catch (e: any) {
    ElMessage.error(e?.message || '发布失败')
  } finally {
    saving.value = false
  }
}

async function loadDetail(id: number) {
  try {
    detail.value = await get(`/announcements/${id}`)
  } catch (e: any) {
    ElMessage.error(e?.message || '加载详情失败')
  }
}

async function openDetail(row: any) {
  detail.value = null
  detailVisible.value = true
  await loadDetail(row.id)
}

async function approveOrReject(approve: boolean) {
  if (!detail.value) return
  let comment = ''
  if (!approve) {
    try {
      const res = await ElMessageBox.prompt('请输入驳回原因（必填）', '驳回公告', {
        confirmButtonText: '确认驳回',
        cancelButtonText: '取消',
        inputType: 'textarea',
        inputValidator: (v) => (v && v.trim() ? true : '驳回时请填写原因'),
      })
      comment = (res as any).value.trim()
    } catch {
      return
    }
  } else {
    try {
      const res = await ElMessageBox.prompt('审核意见（可选）', '审核通过', {
        confirmButtonText: '通过并发布',
        cancelButtonText: '取消',
        inputPlaceholder: '可填写审核意见',
      })
      comment = ((res as any).value || '').trim()
    } catch {
      return
    }
  }
  acting.value = true
  try {
    if (approve) await post(`/announcements/${detail.value.id}/approve`, { comment })
    else await post(`/announcements/${detail.value.id}/reject`, { comment })
    ElMessage.success(approve ? '已通过并发布' : '已驳回')
    await loadDetail(detail.value.id)
    await load()
  } catch (e: any) {
    ElMessage.error(e?.message || '操作失败')
  } finally {
    acting.value = false
  }
}

async function offline() {
  if (!detail.value) return
  try {
    await ElMessageBox.confirm(`确定下架公告「${detail.value.title}」？下架后三系统将同步下架。`, '下架公告', {
      type: 'warning',
      confirmButtonText: '下架',
      cancelButtonText: '取消',
    })
  } catch {
    return
  }
  acting.value = true
  try {
    await post(`/announcements/${detail.value.id}/offline`)
    ElMessage.success('公告已下架')
    await loadDetail(detail.value.id)
    await load()
  } catch (e: any) {
    ElMessage.error(e?.message || '下架失败')
  } finally {
    acting.value = false
  }
}

async function repush() {
  if (!detail.value) return
  acting.value = true
  try {
    await post(`/settings/announcements/${detail.value.id}/repush`)
    ElMessage.success('已重新推送')
    await loadDetail(detail.value.id)
  } catch (e: any) {
    ElMessage.error(e?.message || '推送失败')
  } finally {
    acting.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.ann-title {
  font-weight: 650;
  color: #1f2937;
  margin-bottom: 3px;
}
.ann-summary {
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  max-width: 460px;
}
.img-strip {
  display: flex;
  gap: 8px;
  flex-wrap: wrap;
}
.img-tile {
  position: relative;
  width: 92px;
  height: 68px;
  border-radius: 8px;
  overflow: hidden;
  border: 1px solid var(--boss-border);
}
.img-tile img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  display: block;
}
.img-remove {
  position: absolute;
  top: 2px;
  right: 2px;
  width: 18px;
  height: 18px;
  padding: 0;
  border: none;
  border-radius: 50%;
  background: rgba(0, 0, 0, 0.55);
  color: #fff;
  line-height: 18px;
  cursor: pointer;
}
.img-add {
  width: 92px;
  height: 68px;
  border: 1px dashed var(--boss-border);
  border-radius: 8px;
  background: #f8fafc;
  color: var(--boss-muted);
  cursor: pointer;
}
.detail-title {
  font-size: 18px;
  font-weight: 800;
  color: #111827;
  margin-bottom: 8px;
}
.detail-content {
  font-size: 14.5px;
}
.detail-images {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin-top: 12px;
}
.detail-img {
  width: 150px;
  height: 110px;
  border-radius: 8px;
  border: 1px solid var(--boss-border);
  cursor: pointer;
}
.stat-row {
  display: grid;
  grid-template-columns: repeat(3, 1fr);
  gap: 10px;
}
.stat-box {
  background: #f8fafc;
  border-radius: 10px;
  padding: 12px;
  text-align: center;
  border: 1px solid #eef2f7;
}
.stat-box__num {
  font-size: 21px;
  font-weight: 800;
  color: #111827;
}
.stat-box__label {
  font-size: 12px;
  color: var(--boss-muted);
  margin-top: 3px;
}
.delivery-row {
  padding: 10px 0;
  border-bottom: 1px solid #f1f5f9;
}
.delivery-row:last-child {
  border-bottom: none;
}
.delivery-row__main {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 4px;
}
.delivery-error {
  color: #dc2626;
  word-break: break-word;
}
.drawer-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  flex-wrap: wrap;
  padding: 12px;
  background: #fff;
  border-radius: 12px;
  border: 1px solid var(--boss-border);
  margin-top: 4px;
}
.drawer-actions:empty {
  display: none;
}
</style>
