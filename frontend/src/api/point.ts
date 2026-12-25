import request from '@/utils/request'
import type { Enabled } from '@/types'

export interface IotPointVO {
  id: number
  deviceId: number
  collectTaskId: number | null
  pointCode: string
  pointName: string
  functionCode: 1 | 2 | 3 | 4
  registerAddress: number
  dataType: 'BOOL' | 'INT16' | 'UINT16' | 'UINT32' | 'FLOAT32'
  byteOrder: string | null
  scaleFactor: number | null
  valueOffset: number | null
  unit: string | null
  enabled: Enabled
  writable: Enabled
}

export function getDevicePoints(deviceId: number): Promise<IotPointVO[]> {
  return request.get(`/devices/${deviceId}/points`)
}
