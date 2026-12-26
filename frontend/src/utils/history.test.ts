import { afterEach, expect, it, vi } from 'vitest'
import { getPointHistory, type PointHistoryVO } from '@/api/telemetry'
import { buildSeries, loadSegment, segmentSize, historyRange, recentRange } from './history'

vi.mock('@/api/telemetry', () => ({ getPointHistory: vi.fn() }))
const history = vi.mocked(getPointHistory)
const range = historyRange('2026-12-31T23:59:59', '2027-01-01T00:00:06')
const start = new Date(2026, 11, 31, 23, 59, 59).getTime()

function sample(ms: number, value: PointHistoryVO['value'] = ms): PointHistoryVO {
  return {
    sampleId: String(ms),
    pointId: 101,
    deviceId: 1,
    value,
    rawHex: null,
    collectedAt: new Date(start + ms).toLocaleString('sv-SE') + '.' + String(ms % 1000).padStart(3, '0'),
    quality: value == null ? 'BAD' : 'GOOD',
    failureType: value == null ? 'TIMEOUT' : null,
    failureReason: null,
  }
}
afterEach(() => vi.resetAllMocks())

it('最近一小时使用浏览器本地时间，跨日时保留日期', () => {
  vi.useFakeTimers()
  try {
    vi.setSystemTime(new Date(2027, 0, 1, 0, 30, 15))
    expect(recentRange(60)).toEqual(['2026-12-31T23:30:15', '2027-01-01T00:30:15'])
  } finally {
    vi.useRealTimers()
  }
})

it('跨年查询保留输入时间，补齐秒和毫秒，拒绝空值和逆序区间', () => {
  expect(historyRange('2026-12-31T23:59:59.01', '2027-01-01T00:01')).toEqual({
    from: '2026-12-31 23:59:59.010',
    to: '2027-01-01 00:01:00.000',
  })
  expect(range).toEqual({ from: '2026-12-31 23:59:59.000', to: '2027-01-01 00:00:06.000' })
  expect(() => historyRange('', '')).toThrow('有效')
  expect(() => historyRange('2026-12-31T12:00', '2026-12-31T12:00')).toThrow('早于')
  expect(() => historyRange('2027-01-01T00:00', '2026-12-31T23:00')).toThrow('早于')
})

it('固定时间窗口合并降序页，保留同一毫秒的不同样本', async () => {
  const records = Array.from({ length: 1000 }, (_, i) => sample(1000 - i))
  history.mockResolvedValueOnce({ page: 1, size: 1000, total: 1001, records }).mockResolvedValueOnce({
    page: 2,
    size: 1000,
    total: 1001,
    records: [{ ...sample(1), sampleId: 'other' }],
  })
  const signal = new AbortController().signal
  const result = await loadSegment(101, range, 1, signal)
  expect(history).toHaveBeenNthCalledWith(2, 101, { ...range, page: 2, size: 1000 }, signal)
  expect(result.records).toHaveLength(1001)
  expect(result.records.slice(0, 2).map((row) => row.sampleId)).toEqual(['other', '1'])
  expect(result.records[1000].sampleId).toBe('1000')
})

it('超过一段按偏移页读取，以本段最后一条样本作为横轴终点', async () => {
  const signal = new AbortController().signal
  const total = segmentSize + 1
  history.mockResolvedValue({ page: 6, size: 1000, total, records: [sample(1000)] })
  const result = await loadSegment(101, range, 2, signal, total)
  expect(history).toHaveBeenCalledWith(101, { ...range, page: 6, size: 1000 }, signal)
  expect(buildSeries(result)).toMatchObject({ start: range.from, end: sample(1000).collectedAt })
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

it('保留零值和布尔值，仅在真实失败记录处断线', () => {
  const records = [sample(0, 0), sample(1000, false), sample(2000, null), sample(3000, true), sample(6000, 2)]
  const result = { records, total: 5, range, segment: 1 }
  const series = buildSeries(result)
  expect(series.start).toBe(range.from)
  expect(series.end).toBe(range.to)
  expect(series.values[0][0]).toBe('2026-12-31 23:59:59.000')
  expect(series.values[1][0]).toBe('2027-01-01 00:00:00.000')
  expect(series.values.map(([, v]) => v)).toEqual([0, 0, null, 1, 2])
  expect(series.failures).toEqual([records[2]])
  expect(series.values.map(([time]) => time)).toEqual(records.map((row) => row.collectedAt))
})

it('全部失败时保留原始时间，不补零或插入额外样本', () => {
  const records = [sample(2000, null), sample(3500, null)]
  const series = buildSeries({ records, total: records.length, range, segment: 1 })
  expect(series.values).toEqual(records.map((row) => [row.collectedAt, null]))
  expect(series.failures).toEqual(records)
})
