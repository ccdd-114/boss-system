<template>
  <div class="page xiaoche-page">
    <div class="page-head">
      <div>
        <h2 class="page-head__title">小澈 · 经营智能助手</h2>
        <p class="page-head__desc">基于三系统实时经营数据汇总、查询与分析，支持直接提问</p>
      </div>
      <el-button type="primary" :icon="Plus" @click="newConversation">新对话</el-button>
    </div>

    <div class="chat-layout">
      <div class="card conv-panel">
        <div class="conv-title">历史会话</div>
        <div v-loading="convLoading" class="conv-list">
          <div v-if="!conversations.length && !convLoading" class="muted conv-empty">暂无会话</div>
          <div
            v-for="c in conversations"
            :key="c.id"
            class="conv-row"
            :class="{ 'conv-row--active': currentId === c.id }"
            @click="openConversation(c.id)"
          >
            <el-icon><ChatLineRound /></el-icon>
            <div class="conv-row__main">
              <div class="conv-row__title">{{ c.title || '新对话' }}</div>
              <div class="muted conv-row__time">{{ fmtTime(c.updatedAt || c.createdAt) }}</div>
            </div>
          </div>
        </div>
      </div>

      <div class="card chat-panel">
        <div class="chat-messages" ref="msgBox">
          <div v-if="!messages.length" class="chat-welcome">
            <div class="welcome-icon">
              <el-icon :size="34"><MagicStick /></el-icon>
            </div>
            <div class="welcome-title">你好，我是小澈</div>
            <div class="welcome-desc">可以问我三系统的经营情况、项目进展、风险待办等</div>
            <div class="suggestions">
              <div v-for="s in suggestions" :key="s" class="suggestion" @click="ask(s)">{{ s }}</div>
            </div>
          </div>
          <div v-for="(m, i) in messages" :key="m.id || i" class="chat-msg" :class="'chat-msg--' + (m.role || 'assistant')">
            <div class="chat-avatar" :class="m.role === 'user' ? 'chat-avatar--user' : 'chat-avatar--ai'">
              <el-icon v-if="m.role === 'user'"><User /></el-icon>
              <el-icon v-else><MagicStick /></el-icon>
            </div>
            <div class="chat-bubble-wrap">
              <div class="chat-bubble pre-wrap">{{ m.content }}</div>
              <div v-if="(m.sources || []).length" class="chat-sources">
                <span class="muted">参考来源：</span>
                <el-tag v-for="(src, si) in m.sources" :key="si" size="small" effect="plain" class="src-tag">
                  {{ sourceText(src) }}
                </el-tag>
              </div>
              <div class="chat-meta muted">
                <span v-if="m.createdAt">{{ fmtTime(m.createdAt) }}</span>
                <span v-if="m.mode === 'fallback' || m.notice">{{ m.notice || '规则模式回答' }}</span>
              </div>
            </div>
          </div>
          <div v-if="sending" class="chat-msg chat-msg--assistant">
            <div class="chat-avatar chat-avatar--ai"><el-icon><MagicStick /></el-icon></div>
            <div class="chat-bubble-wrap">
              <div class="chat-bubble typing">小澈正在汇总分析数据<span class="dot">.</span><span class="dot">.</span><span class="dot">.</span></div>
            </div>
          </div>
        </div>

        <div class="chat-input">
          <el-input
            v-model="input"
            type="textarea"
            :rows="2"
            resize="none"
            maxlength="2000"
            placeholder="输入问题，Enter 发送，Shift+Enter 换行"
            @keydown.enter.exact.prevent="send"
          />
          <el-button type="primary" :loading="sending" :disabled="!input.trim() || sending" @click="send">
            发送
          </el-button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { nextTick, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'
import { get, post } from '@/api/http'
import { fmtTime } from '@/utils/format'

const suggestions = [
  '总结一下本月经营情况',
  '当前有哪些高风险项目和风险事项？',
  '有哪些待审批事项和未读留言？',
  '销售、技术、工程三个系统各有多少进行中业务？',
  '最近公告和督办事项进展如何？',
]

const conversations = ref<any[]>([])
const convLoading = ref(false)
const currentId = ref<number | null>(null)
const messages = ref<any[]>([])
const input = ref('')
const sending = ref(false)
const msgBox = ref<HTMLElement | null>(null)

async function loadConversations() {
  convLoading.value = true
  try {
    const res = await get<any>('/ai/conversations')
    conversations.value = res?.items || []
  } catch (e: any) {
    ElMessage.error(e?.message || '加载会话失败')
  } finally {
    convLoading.value = false
  }
}

function newConversation() {
  currentId.value = null
  messages.value = []
  input.value = ''
}

async function openConversation(id: number) {
  currentId.value = id
  try {
    const res = await get<any>(`/ai/conversations/${id}`)
    messages.value = (res?.messages || []).map((m: any) => ({ ...m, role: m.role === 'user' ? 'user' : 'assistant' }))
    await scrollToBottom()
  } catch (e: any) {
    ElMessage.error(e?.message || '加载会话失败')
  }
}

function ask(text: string) {
  input.value = text
  send()
}

async function send() {
  const text = input.value.trim()
  if (!text || sending.value) return
  input.value = ''
  messages.value.push({ role: 'user', content: text, createdAt: new Date().toISOString() })
  sending.value = true
  await scrollToBottom()
  try {
    const res = await post<any>('/ai/chat', { conversationId: currentId.value || undefined, message: text })
    if (res?.conversationId) currentId.value = res.conversationId
    messages.value.push({
      role: 'assistant',
      content: res?.answer || '（无回答内容）',
      sources: res?.sources || [],
      mode: res?.mode,
      notice: res?.notice,
      createdAt: new Date().toISOString(),
    })
    loadConversations()
    scrollToBottom()
  } catch (e: any) {
    ElMessage.error(e?.message || '小澈回答失败')
    messages.value.push({ role: 'assistant', content: '抱歉，回答失败，请稍后重试。' })
  } finally {
    sending.value = false
  }
}

function sourceText(src: any) {
  if (src === null || src === undefined) return ''
  if (typeof src === 'string') return src
  if (typeof src === 'object') {
    return src.title || src.name || src.label || src.type || src.ref || JSON.stringify(src).slice(0, 40)
  }
  return String(src)
}

async function scrollToBottom() {
  await nextTick()
  if (msgBox.value) {
    msgBox.value.scrollTop = msgBox.value.scrollHeight
  }
}

onMounted(loadConversations)
</script>

<style scoped>
.xiaoche-page {
  display: flex;
  flex-direction: column;
  height: calc(100vh - 60px);
  max-height: calc(100vh - 60px);
}
.chat-layout {
  flex: 1;
  min-height: 0;
  display: grid;
  grid-template-columns: 260px 1fr;
  gap: 14px;
}
.conv-panel {
  padding: 14px 12px;
  display: flex;
  flex-direction: column;
  min-height: 0;
  overflow: hidden;
}
.conv-title {
  font-size: 13px;
  font-weight: 700;
  color: #4b5563;
  padding: 0 6px 10px;
  border-bottom: 1px solid #f1f5f9;
}
.conv-list {
  flex: 1;
  overflow-y: auto;
  padding-top: 6px;
}
.conv-empty {
  text-align: center;
  padding: 20px 0;
}
.conv-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 9px 10px;
  border-radius: 9px;
  cursor: pointer;
  color: #4b5563;
  margin-bottom: 2px;
}
.conv-row:hover {
  background: #f8fafc;
}
.conv-row--active {
  background: var(--boss-primary-soft);
  color: var(--boss-primary);
}
.conv-row__main {
  min-width: 0;
  flex: 1;
}
.conv-row__title {
  font-size: 13px;
  font-weight: 600;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.conv-row__time {
  font-size: 11px;
  margin-top: 1px;
}
.chat-panel {
  display: flex;
  flex-direction: column;
  min-height: 0;
  padding: 0;
  overflow: hidden;
}
.chat-messages {
  flex: 1;
  overflow-y: auto;
  padding: 20px 22px;
  background: linear-gradient(180deg, #fafbff 0%, #f5f7fc 100%);
}
.chat-welcome {
  max-width: 560px;
  margin: 40px auto 0;
  text-align: center;
}
.welcome-icon {
  width: 64px;
  height: 64px;
  margin: 0 auto 14px;
  border-radius: 18px;
  background: linear-gradient(135deg, #3b5bdb, #818cf8);
  color: #fff;
  display: flex;
  align-items: center;
  justify-content: center;
  box-shadow: 0 10px 24px rgba(59, 91, 219, 0.3);
}
.welcome-title {
  font-size: 20px;
  font-weight: 800;
  color: #111827;
  margin-bottom: 6px;
}
.welcome-desc {
  font-size: 13.5px;
  color: #6b7280;
  margin-bottom: 20px;
}
.suggestions {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.suggestion {
  background: #fff;
  border: 1px solid #e5e7eb;
  border-radius: 10px;
  padding: 10px 14px;
  font-size: 13.5px;
  color: #374151;
  cursor: pointer;
  text-align: left;
  transition: all 0.15s;
}
.suggestion:hover {
  border-color: #a5b4fc;
  background: #eef2ff;
  color: #3b5bdb;
}
.chat-msg {
  display: flex;
  gap: 10px;
  margin-bottom: 16px;
}
.chat-msg--user {
  flex-direction: row-reverse;
}
.chat-avatar {
  width: 34px;
  height: 34px;
  border-radius: 10px;
  flex: none;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #fff;
}
.chat-avatar--ai {
  background: linear-gradient(135deg, #3b5bdb, #818cf8);
}
.chat-avatar--user {
  background: linear-gradient(135deg, #0f766e, #14b8a6);
}
.chat-bubble-wrap {
  max-width: 78%;
  min-width: 0;
}
.chat-msg--user .chat-bubble-wrap {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
}
.chat-bubble {
  display: inline-block;
  padding: 11px 14px;
  border-radius: 14px;
  font-size: 14px;
  line-height: 1.7;
  background: #fff;
  border: 1px solid #e9edf5;
  box-shadow: 0 2px 8px rgba(31, 41, 55, 0.04);
  color: #1f2937;
  text-align: left;
}
.chat-msg--user .chat-bubble {
  background: linear-gradient(135deg, #3b5bdb, #4f6ef7);
  color: #fff;
  border: none;
}
.chat-sources {
  margin-top: 6px;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 5px;
}
.src-tag {
  max-width: 240px;
  overflow: hidden;
  text-overflow: ellipsis;
}
.chat-meta {
  margin-top: 4px;
  font-size: 11px;
  display: flex;
  gap: 10px;
}
.chat-msg--user .chat-meta {
  justify-content: flex-end;
}
.typing .dot {
  animation: blink 1.2s infinite;
}
.typing .dot:nth-child(2) {
  animation-delay: 0.2s;
}
.typing .dot:nth-child(3) {
  animation-delay: 0.4s;
}
@keyframes blink {
  0%,
  80%,
  100% {
    opacity: 0.2;
  }
  40% {
    opacity: 1;
  }
}
.chat-input {
  flex: none;
  display: flex;
  gap: 10px;
  align-items: flex-end;
  padding: 12px 16px;
  background: #fff;
  border-top: 1px solid var(--boss-border);
}
.chat-input .el-button {
  height: 54px;
  padding: 0 22px;
}
@media (max-width: 850px) {
  .chat-layout {
    grid-template-columns: 1fr;
  }
  .conv-panel {
    display: none;
  }
  .xiaoche-page {
    height: auto;
  }
  .chat-panel {
    min-height: 70vh;
  }
}
</style>
