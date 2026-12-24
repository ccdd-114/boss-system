export function fmtTime(v?: string | null) {
  if (!v) return '—'
  return String(v).replace('T', ' ').slice(0, 16)
}

export function fmtDate(v?: string | null) {
  if (!v) return '—'
  return String(v).replace('T', ' ').slice(0, 10)
}

export function fmtAmount(v: any) {
  const n = Number(v)
  if (!Number.isFinite(n)) return '—'
  if (Math.abs(n) >= 100000000) return (n / 100000000).toFixed(2) + ' 亿'
  if (Math.abs(n) >= 10000) return (n / 10000).toFixed(2) + ' 万'
  return n.toLocaleString('zh-CN', { maximumFractionDigits: 2 })
}

export function fmtMoney(v: any) {
  const n = Number(v)
  if (!Number.isFinite(n)) return '—'
  return '¥' + n.toLocaleString('zh-CN', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
}

export function severityColor(level?: string) {
  switch ((level || '').toUpperCase()) {
    case 'HIGH':
    case 'URGENT':
      return '#ef4444'
    case 'MEDIUM':
    case 'WARNING':
      return '#f59e0b'
    case 'LOW':
      return '#3b82f6'
    default:
      return '#9ca3af'
  }
}

export function severityLabel(level?: string) {
  switch ((level || '').toUpperCase()) {
    case 'HIGH':
      return '高'
    case 'MEDIUM':
      return '中'
    case 'LOW':
      return '低'
    default:
      return level || '—'
  }
}

export const SYSTEM_COLORS: Record<string, string> = {
  CRM: '#3b82f6',
  TECH: '#8b5cf6',
  EPC: '#10b981',
  BOSS: '#f59e0b',
}

export const SYSTEM_NAMES: Record<string, string> = {
  CRM: '销售 CRM',
  TECH: '技术支持',
  EPC: '工程管理',
  BOSS: '调度台',
}

export function systemColor(code?: string) {
  return SYSTEM_COLORS[(code || '').toUpperCase()] || '#6b7280'
}

export function systemName(code?: string) {
  const c = (code || '').toUpperCase()
  return SYSTEM_NAMES[c] || code || '—'
}

export function announcementCategoryLabel(c?: string) {
  switch (c) {
    case 'COMPANY':
      return '公司公告'
    case 'SYSTEM':
      return '系统通知'
    case 'BUSINESS':
      return '业务提醒'
    case 'URGENT':
      return '紧急通知'
    default:
      return c || '—'
  }
}

export function announcementCategoryType(c?: string): any {
  switch (c) {
    case 'COMPANY':
      return 'primary'
    case 'SYSTEM':
      return 'info'
    case 'BUSINESS':
      return 'success'
    case 'URGENT':
      return 'danger'
    default:
      return 'info'
  }
}

export function announcementStatusLabel(s?: string) {
  switch (s) {
    case 'PUBLISHED':
      return '已发布'
    case 'PENDING_REVIEW':
      return '待审核'
    case 'SCHEDULED':
      return '定时发布'
    case 'DRAFT':
      return '草稿'
    case 'REJECTED':
      return '已驳回'
    case 'OFFLINE':
      return '已下架'
    default:
      return s || '—'
  }
}

export function announcementStatusType(s?: string): any {
  switch (s) {
    case 'PUBLISHED':
      return 'success'
    case 'PENDING_REVIEW':
      return 'warning'
    case 'REJECTED':
      return 'danger'
    case 'OFFLINE':
      return 'info'
    case 'SCHEDULED':
      return 'primary'
    default:
      return 'info'
  }
}
