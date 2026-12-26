import request from '@/utils/request'
import type { Enabled } from '@/types'

export interface IotDeviceVO {
  id: number
  deviceCode: string
  deviceName: string
  deviceType: string
  host: string
  port: number
  unitId: number
  enabled: Enabled
  status: 'UNKNOWN' | 'ONLINE' | 'OFFLINE'
  /** 最近有效响应时间。保留接口原文。 */
  lastSeenAt: string | null
  /** 最近成功采集时间，精确到毫秒。 */
  lastSuccessAt: string | null
  consecutiveFailureCount: number
  lastError: string | null
}

export function getDevices(): Promise<IotDeviceVO[]> {
  return request.get('/devices')
}

export function getDevice(deviceId: number): Promise<IotDeviceVO> {
  return request.get(`/devices/${deviceId}`)
}
