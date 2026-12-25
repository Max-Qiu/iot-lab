import request from '@/utils/request'
import type { PageResult } from '@/types'

interface Reading {
  pointId: number
  value: number | boolean | null
  failureType: string | null
  failureReason: string | null
}

export interface PointLatestVO extends Reading {
  pointCode: string
  pointName: string
  unit: string | null
  collectedAt: string | null
  lastAttemptAt: string | null
  quality: 'GOOD' | 'BAD' | 'STALE' | null
  lastQuality: 'GOOD' | 'BAD' | null
}

export interface PointHistoryVO extends Reading {
  deviceId: number
  sampleId: string
  quality: 'GOOD' | 'BAD'
  collectedAt: string
  rawHex: string | null
}

export interface PointHistoryQueryRequest {
  /** 带时区的 ISO 时间，查询区间为 [from, to)。 */
  from: string
  to: string
  page?: number
  size?: number
}

export function getDeviceLatest(deviceId: number): Promise<PointLatestVO[]> {
  return request.get(`/devices/${deviceId}/latest`)
}

export function getPointHistory(
  pointId: number,
  params: PointHistoryQueryRequest,
  signal?: AbortSignal
): Promise<PageResult<PointHistoryVO>> {
  return request.get(`/points/${pointId}/history`, { params, signal })
}
