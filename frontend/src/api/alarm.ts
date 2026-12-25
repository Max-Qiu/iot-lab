import request from '@/utils/request'
import type { PageResult } from '@/types'

export type AlarmStatus = 'ACTIVE' | 'RECOVERED'

export interface AlarmVO {
  id: number
  ruleId: number
  ruleName: string | null
  deviceId: number
  deviceName: string | null
  pointId: number
  pointName: string | null
  unit: string | null
  severity: string
  status: AlarmStatus
  triggeredAt: string
  triggerValue: number
  recoveredAt: string | null
  recoveredValue: number | null
  acknowledgedAt: string | null
  acknowledgedBy: string | null
}

export interface AlarmQueryRequest {
  deviceId?: number
  pointId?: number
  status?: AlarmStatus
  acknowledged?: boolean
  page: number
  size: number
}

export function getAlarms(params: AlarmQueryRequest, signal?: AbortSignal): Promise<PageResult<AlarmVO>> {
  return request.get('/alarms', { params, signal })
}

export function acknowledgeAlarm(id: number, acknowledgedBy: string): Promise<void> {
  // 数字超出 JavaScript 安全整数范围时，禁止将舍入后的 ID 用于更新其他事件。
  if (!Number.isSafeInteger(id) || id < 1) throw new Error('告警事件 ID 无效')
  return request.post(`/alarms/${id}/acknowledge`, { acknowledgedBy })
}
