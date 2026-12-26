import { getPointHistory, type PointHistoryVO } from '@/api/telemetry'

const pageSize = 1000
export const segmentSize = 5 * pageSize
export type TimeRange = { from: string; to: string }

export function recentRange(minutes: number): [string, string] {
  const end = Date.now()
  const input = (ms: number) => new Date(ms).toLocaleString('sv-SE').replace(' ', 'T')
  return [input(end - minutes * 60000), input(end)]
}

// datetime-local 允许省略秒，查询参数按接口约定补齐三位毫秒。
export function historyRange(start: string, end: string): TimeRange {
  const normalize = (value: string) => {
    if (!value) throw new Error('请选择有效的起止时间')
    const local = value.replace('T', ' ')
    if (local.length === 16) return local + ':00.000'
    if (local.length === 19) return local + '.000'
    return local.padEnd(23, '0')
  }
  const from = normalize(start)
  const to = normalize(end)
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

export function buildSeries({ records, range, total, segment }: HistorySegment) {
  // 分段内侧以本段样本为界，最外侧保留用户选择的查询范围。
  const start = segment * segmentSize < total ? records[0].collectedAt : range.from
  const end = segment > 1 ? records[records.length - 1].collectedAt : range.to
  const values: [string, number | null][] = []
  const failures: PointHistoryVO[] = []
  for (const row of records) {
    if (row.quality === 'BAD' || row.value == null) {
      values.push([row.collectedAt, null])
      failures.push(row)
    } else {
      values.push([row.collectedAt, Number(row.value)])
    }
  }
  return { start, end, values, failures }
}
