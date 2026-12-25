import request from '@/utils/request'
import type { Enabled } from '@/types'

export interface IotCollectTaskVO {
  id: number
  deviceId: number
  taskName: string
  intervalMs: number
  timeoutMs: number
  retryCount: number
  enabled: Enabled
}

export function getCollectTasks(): Promise<IotCollectTaskVO[]> {
  return request.get('/collect-tasks')
}
