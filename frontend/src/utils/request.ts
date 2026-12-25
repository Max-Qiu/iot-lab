import axios from 'axios'
import type { ApiErrorVO } from '@/types'

const request = axios.create({
  baseURL: import.meta.env.VITE_API_BASE_URL || '/api',
  timeout: 15000,
})

// REST 成功时直接返回实体、数组或分页对象。错误保留原始 AxiosError，交给页面决定展示方式。
request.interceptors.response.use((response) => response.data)

export function errorMessage(error: unknown): string {
  if (!axios.isAxiosError<ApiErrorVO>(error)) return '读取失败，请稍后重试'
  const message = error.response?.data?.message
  if (message) return message
  if (error.code === 'ECONNABORTED') return '请求超时，请检查服务状态后重试'
  if (!error.response || [500, 502, 504].includes(error.response.status)) {
    return '请检查 iot-server 是否已启动，以及接口代理地址是否正确。'
  }
  return `请求失败（HTTP ${error.response.status}）`
}

export default request
