<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h2 class="page-head__title">留言反馈</h2>
        <p class="page-head__desc">统一收件箱，查看并回复来自销售、技术、工程系统的留言与反馈</p>
      </div>
      <div class="flex gap-8">
        <el-button :loading="loading" :icon="Refresh" @click="load">刷新</el-button>
        <el-button type="primary" :icon="Plus" @click="openCreate">发起留言</el-button>
      </div>
    </div>

    <div class="feedback-layout">
      <div class="card list-panel">
        <div class="toolbar">
          <el-select v-model="filters.system" clearable placeholder="全部系统" style="width: 130px" @change="search">
            <el-option label="销售 CRM" value="CRM" />
            <el-option label="技术支持" value="TECH" />
            <el-option label="工程管理" value="EPC" />
          </el-select>
          <el-checkbox v-model="filters.unread" border @change="search">只看未读</el-checkbox>
          <el-input v-model="filters.keyword" clearable placeholder="搜索标题/留言人" style="width: 170px" @keyup.enter="search" @clear="search" />
          <span class="unread-badge">未读 {{ unreadCount }}</span>
        </div>

        <div v-loading="loading" class="thread-list">
          <div v-if="!items.length && !loading" class="empty-box">暂无留言</div>
          <div
            v-for="t in items"
            :key="t.id"
            class="thread-row"
            :class="{ 'thread-row--active': activeId === t.id }"
            @click="openThread(t.id)"
          >
            <div class="thread-row__top">
              <el-tag size="small" effect="plain" :color="systemColor(t.sourceSystem)" style="color: #fff; border: none">
                {{ systemName(t.sourceSystem) }}
              </el-tag>
              <el-tag v-if="t.unread" size="small" type="danger" effect="dark">未读</el-tag>
              <el-tag size="small" :type="t.status === 'CLOSED' ? 'info' : 'success'" effect="plain">
                {{ t.status === 'CLOSED' ? '已关闭' : '进行中' }}
              </el-tag>
              <span class="muted thread-row__time">{{ fmtTime(t.lastMessageAt || t.createdAt) }}</span>
            </div>
            <div class="thread-row__title">{{ t.title }}</div>
            <div class="muted thread-row__meta">
              <span>{{ t.lastFromBoss ? '总经理' : '对方' }}：{{ t.targetName || '—' }}</span>
              <span v-if="t.projectName || t.projectNo"> · {{ t.projectName || t.projectNo }}</span>
              <span> · {{ t.messageCount ?? 0 }} 条消息</span>
            </div>
            <div class="muted thread-row__last">{{ t.lastFromBoss ? '我方：' : '' }}{{ t.lastMessage || '' }}</div>
          </div>
        </div>

        <div class="pagination-bar">
          <el-pagination
            v-model:current-page="pageNo"
            :page-size="pageSize"
            :total="total"
            small
            layout="prev, pager, next"
            @current-change="load"
          />
        </div>
      </div>

      <div class="card detail-panel">
        <template v-if="activeThread">
          <div class="detail-panel__head">
            <div>
              <div class="detail-panel__title">{{ activeThread.title }}</div>
              <div class="muted detail-panel__meta">
                <el-tag size="small" effect="plain" :color="systemColor(activeThread.sourceSystem)" style="color: #fff; border: none">
                  {{ systemName(activeThread.sourceSystem) }}
                </el-tag>
                <span>对象：{{ activeThread.targetName || '—' }}</span>
                <span v-if="activeThread.projectNo || activeThread.projectName">
                  项目：{{ activeThread.projectName || activeThread.projectNo }}（{{ activeThread.projectNo || '—' }}）
                </span>
                <span>创建：{{ fmtTime(activeThread.createdAt) }}</span>
              </div>
            </div>
            <el-button v-if="activeThread.unread" size="small" @click="markRead">标记已读</el-button>
          </div>

          <div v-loading="detailLoading" class="messages">
            <div
              v-for="msg in activeThread.messages || []"
              :key="msg.id"
              class="msg"
              :class="{ 'msg--boss': msg.fromBoss }"
            >
              <div class="msg__head">
                <span class="msg__author">{{ msg.authorName || (msg.fromBoss ? '总经理' : '对方') }}</span>
                <el-tag v-if="msg.fromBoss" size="small" type="warning" effect="plain">调度台</el-tag>
                <span v-else-if="msg.authorRole" class="muted">{{ msg.authorRole }}</span>
                <span class="muted msg__time">{{ fmtTime(msg.createdAt) }}</span>
              </div>
              <div class="msg__body pre-wrap">{{ msg.content }}</div>
            </div>
            <div v-if="!(activeThread.messages || []).length" class="empty-box">暂无消息</div>
          </div>

          <div class="reply-box">
            <el-input
              v-model="replyText"
              type="textarea"
              :rows="3"
              maxlength="2000"
              show-word-limit
              placeholder="输入回复内容，回复将同步到来源系统"
            />
            <div class="reply-box__actions">
              <el-button type="primary" :loading="replying" :disabled="!replyText.trim()" @click="submitReply">
                发送回复
              </el-button>
            </div>
          </div>
        </template>
        <div v-else class="empty-detail">
          <el-empty description="选择左侧留言查看详情并回复" :image-size="80" />
        </div>
      </div>
    </div>

    <!-- 新建留言 -->
    <el-dialog v-model="createVisible" title="发起留言" width="560px" append-to-body>
      <el-form label-width="86px">
        <el-form-item label="目标系统" required>
          <el-select v-model="createForm.sourceSystem" style="width: 100%" @change="loadTargets">
            <el-option label="销售 CRM" value="CRM" />
            <el-option label="技术支持" value="TECH" />
            <el-option label="工程管理" value="EPC" />
          </el-select>
        </el-form-item>
        <el-form-item label="接收人" required>
          <el-select
            v-model="createForm.targetUserId"
            filterable
            :loading="targetsLoading"
            placeholder="请选择接收人"
            style="width: 100%"
          >
            <el-option
              v-for="u in targets.users"
              :key="String(u.id)"
              :label="u.name + (u.role ? `（${u.role}）` : '') + (u.extra ? ` · ${u.extra}` : '')"
              :value="String(u.id)"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="关联项目">
          <el-select
            v-model="createForm.projectId"
            filterable
            clearable
            :loading="targetsLoading"
            placeholder="可选，不选则为通用留言"
            style="width: 100%"
          >
            <el-option
              v-for="p in targets.projects"
              :key="String(p.id)"
              :label="(p.projectNo ? p.projectNo + ' · ' : '') + (p.projectName || '')"
              :value="String(p.id)"
            />
          </el-select>
          <div class="muted" style="margin-top: 4px">关联项目为可选项，不关联项目时作为通用留言发送</div>
        </el-form-item>
        <el-form-item label="标题" required>
          <el-input v-model="createForm.title" maxlength="200" show-word-limit placeholder="请输入留言标题" />
        </el-form-item>
        <el-form-item label="内容" required>
          <el-input v-model="createForm.content" type="textarea" :rows="5" maxlength="2000" show-word-limit placeholder="请输入留言内容" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="creating" @click="submitCreate">发送</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Refresh, Plus } from '@element-plus/icons-vue'
import { get, post } from '@/api/http'
import { fmtTime, systemColor, systemName } from '@/utils/format'

const loading = ref(false)
const items = ref<any[]>([])
const total = ref(0)
const unreadCount = ref(0)
const pageNo = ref(1)
const pageSize = 15
const filters = reactive({ system: '', unread: false, keyword: '' })

const activeId = ref<number | null>(null)
const activeThread = ref<any>(null)
const detailLoading = ref(false)
const replyText = ref('')
const replying = ref(false)

const createVisible = ref(false)
const creating = ref(false)
const targetsLoading = ref(false)
const targets = reactive<{ users: any[]; projects: any[] }>({ users: [], projects: [] })
const createForm = reactive({
  sourceSystem: 'EPC',
  targetUserId: '',
  projectId: '',
  title: '',
  content: '',
})

async function load() {
  loading.value = true
  try {
    const res = await get<any>('/feedback/threads', {
      system: filters.system,
      unread: filters.unread ? 1 : undefined,
      keyword: filters.keyword,
      page: pageNo.value - 1,
      size: pageSize,
    })
    items.value = res?.items || []
    total.value = res?.total || 0
    unreadCount.value = res?.unreadCount ?? 0
  } catch (e: any) {
    ElMessage.error(e?.message || '加载留言失败')
  } finally {
    loading.value = false
  }
}

function search() {
  pageNo.value = 1
  load()
}

async function openThread(id: number) {
  activeId.value = id
  detailLoading.value = true
  try {
    activeThread.value = await get(`/feedback/threads/${id}`)
    replyText.value = ''
    if (activeThread.value?.unread) {
      await markReadSilent()
    }
  } catch (e: any) {
    ElMessage.error(e?.message || '加载留言详情失败')
  } finally {
    detailLoading.value = false
  }
}

async function markReadSilent() {
  if (!activeThread.value) return
  try {
    await post(`/feedback/threads/${activeThread.value.id}/read`)
    activeThread.value.unread = false
    const row = items.value.find((x) => x.id === activeThread.value.id)
    if (row) row.unread = false
    unreadCount.value = Math.max(0, unreadCount.value - 1)
  } catch {
    // 忽略
  }
}

async function markRead() {
  await markReadSilent()
  ElMessage.success('已标记已读')
}

async function submitReply() {
  if (!activeThread.value) return
  const content = replyText.value.trim()
  if (!content) return
  replying.value = true
  try {
    await post(`/feedback/threads/${activeThread.value.id}/reply`, { content })
    ElMessage.success('回复已发送')
    replyText.value = ''
    activeThread.value = await get(`/feedback/threads/${activeThread.value.id}`)
    await load()
  } catch (e: any) {
    ElMessage.error(e?.message || '回复失败')
  } finally {
    replying.value = false
  }
}

function openCreate() {
  createForm.sourceSystem = 'EPC'
  createForm.targetUserId = ''
  createForm.projectId = ''
  createForm.title = ''
  createForm.content = ''
  targets.users = []
  targets.projects = []
  createVisible.value = true
  loadTargets()
}

async function loadTargets() {
  createForm.targetUserId = ''
  createForm.projectId = ''
  targets.users = []
  targets.projects = []
  if (!createForm.sourceSystem) return
  targetsLoading.value = true
  try {
    const res = await get<any>('/feedback/targets', { system: createForm.sourceSystem })
    const users = res?.users || res?.items || []
    const projects = res?.projects || []
    targets.users = users.map((u: any) => ({
      id: u.id ?? u.userId ?? u.value,
      name: u.name ?? u.nickname ?? u.realName ?? u.username ?? u.label ?? '',
      role: u.role ?? u.roleName ?? u.roleLabel ?? '',
      extra: u.extra ?? u.deptName ?? u.department ?? '',
    }))
    targets.projects = projects.map((p: any) => ({
      id: p.id ?? p.projectId ?? p.value,
      projectNo: p.projectNo ?? p.no ?? p.code ?? '',
      projectName: p.projectName ?? p.name ?? p.label ?? '',
    }))
  } catch (e: any) {
    ElMessage.error(e?.message || '加载接收对象失败')
  } finally {
    targetsLoading.value = false
  }
}

async function submitCreate() {
  if (!createForm.sourceSystem) {
    ElMessage.warning('请选择目标系统')
    return
  }
  if (!createForm.targetUserId) {
    ElMessage.warning('请选择接收人')
    return
  }
  if (!createForm.title.trim()) {
    ElMessage.warning('请填写标题')
    return
  }
  if (!createForm.content.trim()) {
    ElMessage.warning('请填写内容')
    return
  }
  const user = targets.users.find((u) => String(u.id) === String(createForm.targetUserId))
  const project = targets.projects.find((p) => String(p.id) === String(createForm.projectId))
  creating.value = true
  try {
    await post('/feedback/threads', {
      sourceSystem: createForm.sourceSystem,
      title: createForm.title.trim(),
      content: createForm.content.trim(),
      targetUserId: createForm.targetUserId,
      targetName: user?.name || '',
      projectId: project ? createForm.projectId : undefined,
      projectNo: project?.projectNo || undefined,
    })
    ElMessage.success('留言已发送')
    createVisible.value = false
    pageNo.value = 1
    await load()
  } catch (e: any) {
    ElMessage.error(e?.message || '发送失败')
  } finally {
    creating.value = false
  }
}

onMounted(load)
</script>

<style scoped>
.feedback-layout {
  display: grid;
  grid-template-columns: 420px 1fr;
  gap: 14px;
  align-items: start;
}
.list-panel {
  padding: 14px;
}
.unread-badge {
  margin-left: auto;
  background: #fee2e2;
  color: #dc2626;
  font-size: 12px;
  font-weight: 600;
  padding: 2px 9px;
  border-radius: 10px;
}
.thread-list {
  min-height: 200px;
}
.thread-row {
  padding: 11px 10px;
  border-radius: 10px;
  border: 1px solid transparent;
  border-bottom: 1px solid #f1f5f9;
  cursor: pointer;
  transition: all 0.15s;
}
.thread-row:hover {
  background: #f8fafc;
}
.thread-row--active {
  background: var(--boss-primary-soft);
  border-color: #c7d2fe;
}
.thread-row__top {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  margin-bottom: 5px;
}
.thread-row__time {
  margin-left: auto;
  font-size: 11.5px;
}
.thread-row__title {
  font-size: 14px;
  font-weight: 650;
  color: #1f2937;
  margin-bottom: 3px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.thread-row__meta {
  font-size: 12px;
  margin-bottom: 3px;
}
.thread-row__last {
  font-size: 12px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.empty-box {
  padding: 30px 0;
  text-align: center;
  color: #9ca3af;
  font-size: 13px;
}
.detail-panel {
  min-height: 560px;
  display: flex;
  flex-direction: column;
  padding: 16px 18px;
}
.detail-panel__head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--boss-border);
}
.detail-panel__title {
  font-size: 16px;
  font-weight: 750;
  margin-bottom: 5px;
}
.detail-panel__meta {
  display: flex;
  align-items: center;
  gap: 4px 12px;
  flex-wrap: wrap;
  font-size: 12.5px;
}
.messages {
  flex: 1;
  overflow-y: auto;
  max-height: 460px;
  padding: 14px 2px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}
.msg {
  max-width: 82%;
  align-self: flex-start;
  background: #f8fafc;
  border: 1px solid #eef2f7;
  border-radius: 12px;
  padding: 9px 12px;
}
.msg--boss {
  align-self: flex-end;
  background: #fff7e8;
  border-color: #ffe0b2;
}
.msg__head {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 4px;
  font-size: 12px;
}
.msg__author {
  font-weight: 700;
  color: #374151;
}
.msg__time {
  margin-left: auto;
}
.msg__body {
  font-size: 14px;
  color: #1f2937;
}
.reply-box {
  border-top: 1px solid var(--boss-border);
  padding-top: 12px;
  margin-top: 8px;
}
.reply-box__actions {
  display: flex;
  justify-content: flex-end;
  margin-top: 8px;
}
.empty-detail {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
}
@media (max-width: 1000px) {
  .feedback-layout {
    grid-template-columns: 1fr;
  }
  .detail-panel {
    min-height: 400px;
  }
}
</style>
