<template>
  <div class="boards-page">
    <div class="boards-head">
      <div>
        <div class="boards-head__title-row">
          <h2>系统看板</h2>
          <span class="live-badge"><i />实时</span>
        </div>
        <p class="boards-head__desc">直接查看销售、技术、工程线上看板，点击任意数据即可查看明细</p>
      </div>
      <div class="boards-head__actions">
        <el-button :icon="Refresh" :loading="loading" @click="loadEmbed()">刷新看板</el-button>
        <el-button :icon="isFullscreen ? Close : FullScreen" @click="toggleFullscreen">
          {{ isFullscreen ? '退出全屏' : '全屏' }}
        </el-button>
      </div>
    </div>

    <div class="system-switch">
      <button
        v-for="s in SYSTEMS"
        :key="s.code"
        type="button"
        class="system-tab"
        :class="{ 'is-active': active === s.code }"
        :style="{ '--c': s.color }"
        @click="selectSystem(s.code)"
      >
        <span class="system-tab__icon">
          <el-icon :size="17"><component :is="s.icon" /></el-icon>
        </span>
        <span class="system-tab__text">
          <span class="system-tab__name">{{ s.name }}</span>
          <span class="system-tab__sub">{{ s.subtitle }}</span>
        </span>
        <span v-if="active === s.code" class="system-tab__current">当前</span>
      </button>
    </div>

    <div ref="frameCardRef" class="frame-card">
      <div class="frame-card__bar" :style="{ background: activeMeta.color }" />
      <div class="frame-card__head">
        <div class="frame-card__title">
          <span class="frame-dot" :style="{ background: activeMeta.color }" />
          <span>{{ activeMeta.name }} · {{ activeMeta.boardName }}</span>
          <span v-if="viewerName" class="frame-card__viewer">{{ viewerName }} · 只读</span>
        </div>
        <div class="frame-card__tools">
          <div v-if="active === 'CRM'" class="lang-switch" role="group" aria-label="看板语言">
            <button
              type="button"
              class="lang-switch__btn"
              :class="{ 'is-active': boardLocale === 'zh-CN' }"
              @click="setBoardLocale('zh-CN')"
            >
              中文
            </button>
            <button
              type="button"
              class="lang-switch__btn"
              :class="{ 'is-active': boardLocale === 'en-US' }"
              @click="setBoardLocale('en-US')"
            >
              English
            </button>
          </div>
          <div class="frame-card__meta"><i class="sync-dot" />数据实时同步</div>
        </div>
      </div>
      <div class="frame-wrap">
        <iframe
          v-if="frameReady"
          :key="frameKey"
          ref="iframeRef"
          class="board-frame"
          :src="frameSrc"
          :title="activeMeta.boardName"
          allow="clipboard-read; clipboard-write; fullscreen"
          @load="onFrameLoad"
        />
        <div v-if="loading || frameLoading" class="frame-state">
          <el-icon class="is-loading frame-state__icon" :size="28"><Loading /></el-icon>
          <div class="frame-state__title">正在载入{{ activeMeta.boardName }}</div>
          <div class="frame-state__desc">正在连接线上系统获取最新数据…</div>
        </div>
        <div v-else-if="error" class="frame-state frame-state--error">
          <el-icon class="frame-state__icon" :size="32"><WarningFilled /></el-icon>
          <div class="frame-state__title">看板暂时无法打开</div>
          <div class="frame-state__desc">{{ error }}</div>
          <el-button type="primary" :icon="Refresh" @click="loadEmbed()">重新加载</el-button>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import {
  Close,
  DataAnalysis,
  FullScreen,
  Loading,
  Monitor,
  OfficeBuilding,
  Refresh,
  WarningFilled,
} from '@element-plus/icons-vue'
import { get } from '@/api/http'
import { applyEmbedSession } from '@/utils/embedSession'

const SYSTEMS = [
  {
    code: 'CRM',
    name: '销售 CRM',
    subtitle: '销售看板',
    boardName: '销售看板',
    icon: DataAnalysis,
    color: '#3b82f6',
    path: '/overview?embed=1',
  },
  {
    code: 'TECH',
    name: '技术支持',
    subtitle: '技术看板',
    boardName: '技术看板',
    icon: Monitor,
    color: '#7c5cfc',
    path: '/tech/overview?embed=1',
  },
  {
    code: 'EPC',
    name: '工程管理',
    subtitle: '工程看板',
    boardName: '工程看板',
    icon: OfficeBuilding,
    color: '#0ea472',
    path: '/eng/dashboard/board?embed=1',
  },
]

const BOARD_LOCALE_KEY = 'boss_board_locale'
type BoardLocale = 'zh-CN' | 'en-US'

function readBoardLocale(): BoardLocale {
  try {
    return localStorage.getItem(BOARD_LOCALE_KEY) === 'en-US' ? 'en-US' : 'zh-CN'
  } catch {
    return 'zh-CN'
  }
}

const route = useRoute()
const router = useRouter()
const active = ref('CRM')
const boardLocale = ref<BoardLocale>(readBoardLocale())
const loading = ref(false)
const frameLoading = ref(false)
const frameReady = ref(false)
const frameKey = ref(0)
const error = ref('')
const viewerName = ref('')
const frameCardRef = ref<HTMLElement>()
const iframeRef = ref<HTMLIFrameElement>()
const isFullscreen = ref(false)

let requestSeq = 0
let retryCount = 0

const activeMeta = computed(() => SYSTEMS.find((s) => s.code === active.value) || SYSTEMS[0])

const frameSrc = computed(() => {
  const meta = activeMeta.value
  if (meta.code !== 'CRM') return meta.path
  const sep = meta.path.includes('?') ? '&' : '?'
  return `${meta.path}${sep}lang=${boardLocale.value}`
})

function setBoardLocale(locale: BoardLocale) {
  if (boardLocale.value === locale) return
  boardLocale.value = locale
  try {
    localStorage.setItem(BOARD_LOCALE_KEY, locale)
  } catch {
    // 本地存储不可用时仅切换当前会话
  }
  if (active.value === 'CRM' && frameReady.value) {
    retryCount = 0
    frameLoading.value = true
    frameKey.value += 1
  }
}

function asCode(v: any) {
  const code = String(v || '').toUpperCase()
  return SYSTEMS.some((s) => s.code === code) ? code : 'CRM'
}

function selectSystem(code: string) {
  if (code === active.value) return
  active.value = code
  retryCount = 0
  viewerName.value = ''
  router.replace({ path: '/boards', query: { system: code } })
  loadEmbed()
}

async function loadEmbed() {
  const seq = ++requestSeq
  const code = active.value
  error.value = ''
  loading.value = true
  frameLoading.value = true
  frameReady.value = false
  try {
    const session = await get<any>(`/systems/${code}/embed-session`)
    if (seq !== requestSeq || active.value !== code) return
    applyEmbedSession(session)
    viewerName.value = session.nickname || session.username || ''
    frameKey.value += 1
    frameReady.value = true
  } catch (e: any) {
    if (seq !== requestSeq) return
    frameReady.value = false
    frameLoading.value = false
    error.value = e?.message || '加载失败，请稍后重试'
  } finally {
    if (seq === requestSeq) loading.value = false
  }
}

function retryEmbed() {
  if (retryCount >= 2) {
    frameReady.value = false
    frameLoading.value = false
    error.value = '线上系统登录状态已失效，请点击重新加载'
    return
  }
  retryCount += 1
  loadEmbed()
}

function onFrameLoad() {
  frameLoading.value = false
  try {
    const path = iframeRef.value?.contentWindow?.location.pathname || ''
    if (/(^|\/)login\/?$/.test(path)) {
      retryEmbed()
      return
    }
  } catch {
    // 跨域时忽略（当前部署同源，正常不会走到）
  }
  retryCount = 0
}

function onWindowMessage(e: MessageEvent) {
  if (e.origin !== window.location.origin) return
  if (e.data?.type === 'epc-auth-expired' && active.value === 'EPC') {
    retryEmbed()
  }
}

function onFullscreenChange() {
  isFullscreen.value = document.fullscreenElement === frameCardRef.value
}

async function toggleFullscreen() {
  try {
    if (document.fullscreenElement) {
      await document.exitFullscreen()
    } else if (frameCardRef.value?.requestFullscreen) {
      await frameCardRef.value.requestFullscreen()
    }
  } catch {
    ElMessage.error('切换全屏失败')
  }
}

onMounted(() => {
  active.value = asCode(route.query.system)
  window.addEventListener('message', onWindowMessage)
  document.addEventListener('fullscreenchange', onFullscreenChange)
  loadEmbed()
})

onBeforeUnmount(() => {
  requestSeq += 1
  window.removeEventListener('message', onWindowMessage)
  document.removeEventListener('fullscreenchange', onFullscreenChange)
})
</script>

<style scoped>
.boards-page {
  height: calc(100vh - 64px);
  padding: 20px 24px 22px;
  display: flex;
  flex-direction: column;
  gap: 12px;
  overflow: hidden;
  box-sizing: border-box;
}
.boards-head {
  flex: none;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}
.boards-head__title-row {
  display: flex;
  align-items: center;
  gap: 10px;
}
.boards-head h2 {
  margin: 0;
  font-size: 21px;
  font-weight: 700;
  letter-spacing: -0.2px;
  color: var(--boss-text);
}
.boards-head__desc {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--boss-muted);
}
.live-badge {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 2px 8px;
  border-radius: 999px;
  background: #ecfdf3;
  color: #027a48;
  border: 1px solid #c6f6d5;
  font-size: 11.5px;
  font-weight: 600;
}
.live-badge i,
.sync-dot {
  display: inline-block;
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #12b76a;
  box-shadow: 0 0 0 3px rgba(18, 183, 106, 0.14);
}
.boards-head__actions {
  display: flex;
  align-items: center;
  gap: 8px;
}
.system-switch {
  flex: none;
  display: flex;
  align-items: stretch;
  gap: 5px;
  padding: 5px;
  background: #fff;
  border: 1px solid var(--boss-border);
  border-radius: 16px;
  box-shadow: var(--boss-shadow);
  overflow-x: auto;
}
.system-tab {
  flex: 1;
  min-width: 170px;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 9px 14px;
  border: 0;
  border-radius: 12px;
  background: transparent;
  cursor: pointer;
  text-align: left;
  color: #526075;
  font-family: inherit;
  transition: background 0.15s, box-shadow 0.15s, color 0.15s;
}
.system-tab:hover {
  background: #f7f9fc;
}
.system-tab.is-active {
  background: color-mix(in srgb, var(--c) 9%, #fff);
  color: var(--c);
  box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--c) 28%, #fff);
}
.system-tab__icon {
  width: 32px;
  height: 32px;
  flex: none;
  display: flex;
  align-items: center;
  justify-content: center;
  border-radius: 9px;
  color: var(--c);
  background: color-mix(in srgb, var(--c) 10%, #fff);
}
.system-tab.is-active .system-tab__icon {
  color: #fff;
  background: var(--c);
  box-shadow: 0 4px 10px color-mix(in srgb, var(--c) 32%, transparent);
}
.system-tab__text {
  display: flex;
  flex-direction: column;
  min-width: 0;
  line-height: 1.3;
}
.system-tab__name {
  font-size: 13.5px;
  font-weight: 600;
  color: #1d2939;
  white-space: nowrap;
}
.system-tab.is-active .system-tab__name {
  color: var(--c);
}
.system-tab__sub {
  font-size: 11.5px;
  color: #98a2b3;
  white-space: nowrap;
}
.system-tab__current {
  margin-left: auto;
  font-size: 10.5px;
  font-weight: 600;
  padding: 1px 6px;
  border-radius: 999px;
  color: var(--c);
  background: #fff;
  border: 1px solid color-mix(in srgb, var(--c) 22%, #fff);
  white-space: nowrap;
}
.frame-card {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  background: #fff;
  border: 1px solid var(--boss-border);
  border-radius: 18px;
  box-shadow: 0 10px 30px rgba(15, 23, 42, 0.06);
  overflow: hidden;
}
.frame-card__bar {
  height: 3px;
  flex: none;
  transition: background 0.2s;
}
.frame-card__head {
  height: 44px;
  flex: none;
  padding: 0 16px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  border-bottom: 1px solid #eef1f6;
  background: #fbfcfe;
}
.frame-card__title {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  font-size: 13.5px;
  font-weight: 600;
  color: #1d2939;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.frame-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  flex: none;
}
.frame-card__viewer {
  font-size: 11.5px;
  font-weight: 500;
  color: #667085;
  padding: 2px 8px;
  border-radius: 999px;
  background: #f2f4f9;
}
.frame-card__tools {
  display: flex;
  align-items: center;
  gap: 12px;
  flex: none;
}
.lang-switch {
  display: inline-flex;
  align-items: center;
  padding: 2px;
  border-radius: 8px;
  background: #f2f4f9;
  border: 1px solid #e4e8f0;
}
.lang-switch__btn {
  border: 0;
  background: transparent;
  color: #667085;
  font-family: inherit;
  font-size: 11.5px;
  font-weight: 500;
  line-height: 1;
  padding: 5px 8px;
  border-radius: 6px;
  cursor: pointer;
  white-space: nowrap;
  transition: background 0.15s, color 0.15s, box-shadow 0.15s;
}
.lang-switch__btn:hover {
  color: #1d2939;
}
.lang-switch__btn.is-active {
  background: #fff;
  color: var(--boss-primary);
  font-weight: 600;
  box-shadow: 0 1px 3px rgba(15, 23, 42, 0.12);
}
.frame-card__meta {
  display: flex;
  align-items: center;
  gap: 7px;
  flex: none;
  font-size: 12px;
  color: #667085;
}
.frame-wrap {
  position: relative;
  flex: 1;
  min-height: 0;
  background: #fff;
}
.board-frame {
  width: 100%;
  height: 100%;
  border: 0;
  display: block;
  background: #fff;
}
.frame-state {
  position: absolute;
  inset: 0;
  z-index: 2;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  background: #fff;
  text-align: center;
  padding: 24px;
}
.frame-state__icon {
  color: var(--boss-primary);
}
.frame-state--error .frame-state__icon {
  color: #d97706;
}
.frame-state__title {
  font-size: 15px;
  font-weight: 600;
  color: #1d2939;
}
.frame-state__desc {
  font-size: 13px;
  color: var(--boss-muted);
  max-width: 460px;
  line-height: 1.6;
}
.frame-state .el-button {
  margin-top: 6px;
}
.frame-card:fullscreen {
  border: 0;
  border-radius: 0;
  box-shadow: none;
  background: #fff;
}
@media (max-width: 900px) {
  .boards-page {
    height: calc(100dvh - 64px);
    padding: 14px 12px 14px;
    gap: 10px;
  }
  .boards-head h2 {
    font-size: 19px;
  }
  .boards-head__desc {
    display: none;
  }
  .boards-head__actions .el-button {
    padding: 8px 11px;
  }
  .system-tab {
    min-width: 146px;
    padding: 8px 10px;
  }
  .system-tab__current {
    display: none;
  }
  .frame-card__head {
    height: 40px;
    padding: 0 12px;
  }
  .frame-card__viewer {
    display: none;
  }
  .frame-card__meta {
    font-size: 11.5px;
  }
}
@media (max-width: 560px) {
  .frame-card__meta {
    display: none;
  }
  .system-switch {
    gap: 2px;
    padding: 4px;
  }
  .system-tab {
    flex: 1;
    min-width: 0;
    justify-content: center;
    gap: 6px;
    padding: 8px 6px;
  }
  .system-tab__sub {
    display: none;
  }
  .system-tab__icon {
    width: 26px;
    height: 26px;
    border-radius: 8px;
  }
  .system-tab__name {
    font-size: 12.5px;
  }
}
</style>
