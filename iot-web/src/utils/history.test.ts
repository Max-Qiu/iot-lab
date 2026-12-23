import { afterEach, expect, it, vi } from 'vitest'
import { getPointHistory, type PointHistoryVO } from '@/api/telemetry'
import { buildSeries, loadSegment, segmentSize, utcRange } from './history'

vi.mock('@/api/telemetry', () => ({ getPointHistory: vi.fn() }))
const history = vi.mocked(getPointHistory)
const range = utcRange('2026-12-31T23:59:59', '2027-01-01T00:00:06')
const start = Date.parse(range.from)

function sample(ms: number, value: PointHistoryVO['value'] = ms): PointHistoryVO {
  return {
    sampleId: String(ms),
    pointId: 101,
    deviceId: 1,
    value,
    rawHex: null,
    collectedAt: new Date(start + ms).toISOString(),
    quality: value == null ? 'BAD' : 'GOOD',
    failureType: value == null ? 'TIMEOUT' : null,
    failureReason: null,
  }
}
afterEach(() => vi.resetAllMocks())

it('按 UTC 解析跨年的区间，拒绝空值和逆序区间', () => {
  expect(range).toEqual({ from: '2026-12-31T23:59:59.000Z', to: '2027-01-01T00:00:06.000Z' })
  expect(() => utcRange('', '')).toThrow('有效')
  expect(() => utcRange('2026-12-31T12:00', '2026-12-31T12:00')).toThrow('早于')
  expect(() => utcRange('2027-01-01T00:00', '2026-12-31T23:00')).toThrow('早于')
})

it('固定时间窗口合并降序页，保留同一毫秒的不同样本', async () => {
  const records = Array.from({ length: 1000 }, (_, i) => sample(1000 - i))
  history
    .mockResolvedValueOnce({ page: 1, size: 1000, total: 1001, records })
    .mockResolvedValueOnce({ page: 2, size: 1000, total: 1001, records: [{ ...sample(1), sampleId: 'other' }] })
  const signal = new AbortController().signal
  const result = await loadSegment(101, range, 1, signal)
  expect(history).toHaveBeenNthCalledWith(2, 101, { ...range, page: 2, size: 1000 }, signal)
  expect(result.records).toHaveLength(1001)
  expect(result.records.slice(0, 2).map((row) => row.sampleId)).toEqual(['other', '1'])
  expect(result.records[1000].sampleId).toBe('1000')
})

it('超过一段按偏移页读取，分段外未加载的区间不作为缺口', async () => {
  const signal = new AbortController().signal
  const total = segmentSize + 1
  history.mockResolvedValue({ page: 6, size: 1000, total, records: [sample(1000)] })
  const result = await loadSegment(101, range, 2, signal, total)
  expect(history).toHaveBeenCalledWith(101, { ...range, page: 6, size: 1000 }, signal)
  expect(buildSeries(result, 1000).gaps).toEqual([])
  await expect(loadSegment(101, range, 2, signal, total + 1)).rejects.toThrow('重新查询')
})

it('检测到重复页或请求取消时不输出不完整的曲线', async () => {
  history.mockResolvedValue({ page: 1, size: 1000, total: 2, records: [sample(1), sample(1)] })
  const controller = new AbortController()
  await expect(loadSegment(101, range, 1, controller.signal)).rejects.toThrow('重新查询')
  controller.abort()
  await expect(loadSegment(101, range, 1, controller.signal)).rejects.toThrow()
  expect(history).toHaveBeenCalledTimes(1)
})

it('零值、布尔值保留，失败留空并单独标注，跨越缺测区间不连线', () => {
  const records = [sample(0, 0), sample(1000, false), sample(2000, null), sample(3000, true), sample(6000, 2)]
  const result = { records, total: 5, range, segment: 1 }
  const series = buildSeries(result, 1000)
  expect(series.values.map(([, v]) => v)).toEqual([0, 0, null, 1, null, 2])
  expect(series.failures).toEqual([records[2]])
  expect(series.gaps).toEqual([[start + 3000, start + 6000]])
  expect(buildSeries(result).gaps).toEqual([])
})

it('阈值内不误判，首尾空档也标出，全失败不补零', () => {
  const records = [sample(2000, null), sample(3500, null)]
  const result = { records, total: 2, range, segment: 1 }
  const series = buildSeries(result, 1000)
  expect(series.gaps).toEqual([
    [start, start + 2000],
    [start + 3500, start + 7000],
  ])
  expect(series.values.every(([, v]) => v === null)).toBe(true)
  expect(buildSeries({ ...result, records: [], total: 0 }, 1000).gaps).toEqual([])
})
