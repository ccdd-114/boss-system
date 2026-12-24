import axios, { type AxiosRequestConfig } from 'axios'
import { ElMessage } from 'element-plus'
import { clearAllEmbedSessions } from '@/utils/embedSession'

const instance = axios.create({
  baseURL: '/boss/admin-api',
  timeout: 60000,
})

instance.interceptors.request.use((config) => {
  const token = localStorage.getItem('boss_token')
  if (token) {
    config.headers = config.headers || ({} as any)
    config.headers['Authorization'] = `Bearer ${token}`
  }
  return config
})

instance.interceptors.response.use(
  (res) => {
    const body = res.data
    if (body && typeof body === 'object' && 'code' in body) {
      if (body.code === 0) {
        return body.data
      }
      if (body.code === 401) {
        handleUnauthorized()
      }
      const err: any = new Error(body.msg || '请求失败')
      err.code = body.code
      return Promise.reject(err)
    }
    return body
  },
  (error) => {
    const status = error?.response?.status
    if (status === 401) {
      handleUnauthorized()
      return Promise.reject(new Error('登录已失效，请重新登录'))
    }
    return Promise.reject(new Error(error?.response?.data?.msg || error?.message || '网络异常'))
  },
)

let redirecting = false
function handleUnauthorized() {
  localStorage.removeItem('boss_token')
  localStorage.removeItem('boss_user')
  clearAllEmbedSessions()
  if (!redirecting && !location.hash.includes('/login')) {
    redirecting = true
    ElMessage.error('登录已失效，请重新登录')
    location.hash = '#/login'
    setTimeout(() => (redirecting = false), 1000)
  }
}

export function get<T = any>(url: string, params?: any, config?: AxiosRequestConfig): Promise<T> {
  return instance.get(url, { params: clean(params), ...(config || {}) }) as any
}

export function post<T = any>(url: string, data?: any, config?: AxiosRequestConfig): Promise<T> {
  return instance.post(url, data, config) as any
}

export function put<T = any>(url: string, data?: any, config?: AxiosRequestConfig): Promise<T> {
  return instance.put(url, data, config) as any
}

export function del<T = any>(url: string, config?: AxiosRequestConfig): Promise<T> {
  return instance.delete(url, config) as any
}

function clean(params?: Record<string, any>) {
  if (!params) return undefined
  const out: Record<string, any> = {}
  Object.keys(params).forEach((k) => {
    const v = params[k]
    if (v !== undefined && v !== null && v !== '') out[k] = v
  })
  return out
}

export default instance
