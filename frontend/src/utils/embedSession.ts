/**
 * 系统看板内嵌会话的本地令牌写入/清理。
 * 三个源系统与 BOSS 同源但各自使用独立的存储键，这里只操作源系统自己的键。
 */
type StorageKind = 'localStorage' | 'sessionStorage'

interface EmbedSession {
  systemCode?: string
  accessToken?: string
  refreshToken?: string
  storage?: string
  tokenKeys?: { access?: string; refresh?: string; user?: string }
  userInfo?: Record<string, any> | null
}

interface SystemStorageSpec {
  storage: StorageKind
  keys: string[]
}

const SPECS: Record<string, SystemStorageSpec> = {
  CRM: { storage: 'localStorage', keys: ['m04-access-token', 'm04-refresh-token'] },
  TECH: { storage: 'localStorage', keys: ['ts-access-token', 'ts-refresh-token', 'ts-user'] },
  EPC: { storage: 'sessionStorage', keys: ['epc-pc-access-token', 'epc-pc-refresh-token'] },
}

function storageOf(kind?: string): Storage {
  return kind === 'sessionStorage' ? window.sessionStorage : window.localStorage
}

export function applyEmbedSession(session: EmbedSession) {
  const code = String(session?.systemCode || '').toUpperCase()
  const spec = SPECS[code]
  const store = storageOf(session.storage || spec?.storage)
  const keys = session.tokenKeys || {}
  const accessKey = keys.access || spec?.keys[0]
  const refreshKey = keys.refresh || spec?.keys[1]
  const userKey = keys.user || (code === 'TECH' ? 'ts-user' : '')
  if (!accessKey || !session.accessToken) return
  store.setItem(accessKey, session.accessToken || '')
  if (refreshKey) store.setItem(refreshKey, session.refreshToken || '')
  if (userKey && session.userInfo) store.setItem(userKey, JSON.stringify(session.userInfo))
}

export function clearAllEmbedSessions() {
  Object.values(SPECS).forEach((spec) => {
    const store = storageOf(spec.storage)
    spec.keys.forEach((key) => store.removeItem(key))
  })
}
