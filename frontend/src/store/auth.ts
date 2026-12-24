import { defineStore } from 'pinia'
import { get, post } from '@/api/http'
import { clearAllEmbedSessions } from '@/utils/embedSession'

export interface BossUser {
  id: number
  username: string
  nickname: string
  role: 'BOSS' | 'ADMIN' | string
  token?: string
  expiresAt?: string
}

export const useAuthStore = defineStore('auth', {
  state: () => ({
    token: localStorage.getItem('boss_token') || '',
    user: JSON.parse(localStorage.getItem('boss_user') || 'null') as BossUser | null,
  }),
  getters: {
    isBoss: (state) => state.user?.role === 'BOSS',
    roleLabel: (state) => (state.user?.role === 'BOSS' ? '总经理' : '管理员'),
  },
  actions: {
    async login(username: string, password: string) {
      const data = await post<BossUser>('/auth/login', { username, password })
      this.token = data.token || ''
      const user: BossUser = { ...data }
      delete user.token
      this.user = user
      localStorage.setItem('boss_token', this.token)
      localStorage.setItem('boss_user', JSON.stringify(user))
      return data
    },
    async refreshMe() {
      try {
        const me = await get<BossUser>('/auth/me')
        const user = { ...(me as any) }
        delete user.token
        this.user = user
        localStorage.setItem('boss_user', JSON.stringify(user))
      } catch {
        // 忽略，由拦截器统一处理 401
      }
    },
    async logout() {
      try {
        await post('/auth/logout')
      } catch {
        // 忽略
      }
      this.token = ''
      this.user = null
      localStorage.removeItem('boss_token')
      localStorage.removeItem('boss_user')
      clearAllEmbedSessions()
    },
  },
})
