import { getPointHistory, type PointHistoryVO } from '@/api/telemetry'

const pageSize = 1000
export const segmentSize = 5 * pageSize
export type TimeRange = { from: string; to: string }

export function recentRange(minutes: number): [string, string] {
  const end = Date.now()
  return [new Date(end - minutes * 60000).toISOString().slice(0, 19), new Date(end).toISOString().slice(0, 19)]
}

// 输入框按 UTC 展示，补上时区后解析，避免浏览器按本地时间转换。
export function utcRange(start: string, end: string): TimeRange {
  const parse = (value: string) => {
    const time = Date.parse(value + 'Z')
    if (!Number.isFinite(time) || time < Date.UTC(1000, 0) || time >= Date.UTC(10000, 0)) {
      throw new Error('请选择有效的起止时间')
    }
    return new Date(time).toISOString()
  }
  const from = parse(start)
  const to = parse(end)
  if (from >= to) throw new Error('开始时间必须早于结束时间')
  return { from, to }
}

export async function loadSegment(
  pointId: number,
  range: TimeRange,
  segment: number,
  signal: AbortSignal,
  expectedTotal?: number
) {
  const offset = (segment - 1) * segmentSize
  const records: PointHistoryVO[] = []
  let total = expectedTotal
  const changed = '翻页期间历史数据发生变化，请重新查询'
  for (let i = 0; i < segmentSize / pageSize; i++) {
    signal.throwIfAborted()
    const page = offset / pageSize + i + 1
    const result = await getPointHistory(pointId, { ...range, page, size: pageSize }, signal)
    if (
      !Number.isSafeInteger(result.total) ||
      result.total < 0 ||
      !Array.isArray(result.records) ||
      result.page !== page ||
      result.size !== pageSize ||
      result.records.some((row) => row.pointId !== pointId)
    ) {
      throw new Error('历史数据响应格式错误')
    }
    total ??= result.total
    if (
      result.total !== total ||
      (offset > 0 && offset >= total) ||
      result.records.length !== Math.min(pageSize, total - offset - records.length)
    ) {
      throw new Error(changed)
    }
    records.push(...result.records)
    if (records.length + offset >= total) break
  }
  if (new Set(records.map((row) => row.sampleId)).size !== records.length) throw new Error(changed)
  // 接口按时间和历史主键双降序排列，同一毫秒内的不同样本也要保留。
  records.reverse()
  return { records, total: total ?? 0, range, segment }
}

export type HistorySegment = Awaited<ReturnType<typeof loadSegment>>

export function buildSeries(result: HistorySegment, intervalMs?: number) {
  const { records, range, total, segment } = result
  // 分段边界外还有其他样本，不能把尚未加载的时间误报为缺失。
  const start = segment * segmentSize < total ? Date.parse(records[0].collectedAt) : Date.parse(range.from)
  const end = segment > 1 ? Date.parse(records[records.length - 1].collectedAt) : Date.parse(range.to)
  const values: [number, number | null][] = []
  const gaps: [number, number][] = []
  const failures: PointHistoryVO[] = []
  let previous = start
  function markGap(time: number) {
    // 允许调度抖动。依据当前任务周期推测空档，不能断言历史上一定漏采。
    if (intervalMs && intervalMs > 0 && time - previous > intervalMs * 1.5) {
      gaps.push([previous, time])
      values.push([previous + (time - previous) / 2, null])
    }
    previous = time
  }
  for (const row of records) {
    const time = Date.parse(row.collectedAt)
    markGap(time)
    if (row.quality === 'BAD' || row.value == null) {
      values.push([time, null])
      failures.push(row)
    } else {
      values.push([time, Number(row.value)])
    }
  }
  if (records.length) markGap(end)
  return { start, end, values, gaps, failures }
}
