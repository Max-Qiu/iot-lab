// Node.js 24，使用内置 WebSocket 及 fetch。从项目根目录运行，仅读取接口。
import assert from 'node:assert/strict'
import { writeFile, unlink } from 'node:fs/promises'
import { setTimeout as pause } from 'node:timers/promises'

const base = new URL(process.argv[2] ?? 'http://127.0.0.1:35172')
const ids = [55001, 55002, 55003, 55004, 55005]
const offline = new URL('../backend/iot-server/target/meter3.offline', import.meta.url)
const sessions = []
const history = new Map(ids.map((id) => [id, []]))
const beijingNow = () => new Date().toLocaleString('sv-SE', {
  timeZone: 'Asia/Shanghai', fractionalSecondDigits: 3, year: 'numeric', month: '2-digit',
  day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit', hourCycle: 'h23',
}).replace(',', '.')
const start = beijingNow()
const log = (...args) => console.log(beijingNow(), ...args)
let overview = []
let failure

function subscribe(id) {
  const url = new URL('/ws/telemetry', base)
  url.protocol = base.protocol === 'https:' ? 'wss:' : 'ws:'
  if (id) url.searchParams.set('deviceId', id)
  const ws = new WebSocket(url)
  sessions.push(ws)
  ws.onclose = () => {
    failure = new Error('验收期间实时连接断开')
  }
  ws.onmessage = ({ data }) => {
    try {
      const frame = JSON.parse(data)
      assert.equal(frame.type, id ? 'device' : 'overview', frame.message)
      if (!id) {
        assert.deepEqual(
          frame.devices.map((device) => device.id),
          ids
        )
        overview = frame.devices
        return
      }
      assert.equal(frame.device.id, id)
      assert.deepEqual(
        frame.latest.map((point) => point.pointId),
        [id * 10 + 1, id * 10 + 2]
      )
      const values = history.get(id)
      for (const [index, point] of frame.latest.entries()) {
        assert.ok(point.lastAttemptAt >= (values.at(-1)?.latest[index].lastAttemptAt ?? ''), '最新时间倒退')
      }
      values.push(frame)
    } catch (error) {
      failure = error
    }
  }
}

async function waitFor(condition, description, timeoutMs = 20000) {
  const stop = Date.now() + timeoutMs
  while (!condition()) {
    if (failure) throw failure
    if (Date.now() > stop) throw new Error('等待超时，' + description)
    await pause(100)
  }
  if (failure) throw failure
}

const good = (frame) =>
  frame?.device.status === 'ONLINE' && frame.latest.every((p) => p.quality === 'GOOD' && Number.isFinite(p.value))
const third = () => history.get(55003).at(-1)
function reportThird() {
  const { device, latest } = third()
  const [v, a] = latest
  log(
    '3 号电表',
    device.status,
    v.quality,
    v.value,
    'V',
    a.value,
    'A，最近有效',
    v.collectedAt,
    '最近尝试',
    v.lastAttemptAt,
    '连续失败',
    device.consecutiveFailureCount
  )
}

try {
  subscribe()
  for (const id of ids) subscribe(id)
  await waitFor(
    () =>
      overview.length === 5 &&
      overview.every((d) => d.status === 'ONLINE') &&
      ids.every((id) => {
        const frames = history.get(id).filter(good)
        return frames.length >= 5 && [0, 1].every((i) => new Set(frames.map((f) => f.latest[i].value)).size > 1)
      }),
    '五台电表各有两路变化读数'
  )
  for (const [id, frames] of history) {
    const samples = frames.filter(good)
    log('设备', id, '电压 V / 电流 A', samples.map((f) => f.latest.map((p) => p.value).join('/')).join(' → '))
  }
  reportThird()
  // 只删除此进程独占创建的故障标记，不覆盖已有的手动演示。
  await writeFile(offline, 'week05 acceptance', { flag: 'wx' })
  let lost
  try {
    await waitFor(
      () => third().device.status === 'OFFLINE' && third().latest.every((p) => p.quality === 'BAD'),
      '设备离线和 BAD'
    )
    reportThird()
    lost = third()
    const counts = new Map(ids.map((id) => [id, history.get(id).length]))
    await waitFor(
      () =>
        overview.find((d) => d.id === 55003)?.status === 'OFFLINE' &&
        third().latest.every((p) => p.quality === 'STALE' && p.lastQuality === 'BAD'),
      '保留值过期'
    )
    reportThird()
    await pause(16000)
    if (failure) throw failure
    assert.equal(third().device.status, 'OFFLINE')
    for (const [i, point] of third().latest.entries()) {
      assert.equal(point.quality, 'STALE')
      assert.equal(point.value, lost.latest[i].value)
      assert.equal(point.collectedAt, lost.latest[i].collectedAt)
    }
    for (const id of ids.filter((id) => id !== 55003)) {
      const frames = history.get(id).slice(counts.get(id))
      assert.ok(frames.length >= 5 && frames.every(good))
      const times = new Set(frames.map((f) => f.latest[0].collectedAt))
      assert.ok(times.size >= 5)
      log('故障期间设备', id, '持续正常，收到不同采集时间', times.size, '个')
    }
  } finally {
    await unlink(offline)
  }
  await waitFor(
    () =>
      good(third()) &&
      third().device.consecutiveFailureCount === 0 &&
      third().device.lastError == null &&
      third().latest[0].collectedAt > lost.latest[0].collectedAt &&
      overview.every((d) => d.status === 'ONLINE'),
    '重连恢复',
    45000
  )
  reportThird()
  const end = beijingNow()
  // 等待异步批次提交后，在固定的同一窗口核对历史和推送。
  for (const point of third().latest) {
    const url = new URL('/api/points/' + point.pointId + '/history', base)
    url.search = new URLSearchParams({ from: start, to: end, size: 1000 })
    let rows = []
    await waitForHistory()
    async function waitForHistory() {
      for (let tries = 0; tries < 15; tries++) {
        const response = await fetch(url, { signal: AbortSignal.timeout(5000) })
        assert.equal(response.status, 200)
        const page = await response.json()
        rows = page.records
        assert.equal(rows.length, page.total)
        if (rows.some((row) => row.collectedAt === point.collectedAt && row.value === point.value)) return
        await pause(500)
      }
      throw new Error('恢复样本尚未落库')
    }
    const bad = rows.filter((row) => row.quality === 'BAD')
    assert.ok(bad.length > 0 && bad.every((row) => row.value === null))
    assert.ok(rows.some((row) => row.quality === 'GOOD' && row.collectedAt < bad.at(-1).collectedAt))
    assert.equal(new Set(rows.map((row) => row.sampleId)).size, rows.length)
    log('历史核对', point.pointId, start, end, '共', rows.length, '条，失败', bad.length, '条，恢复值一致')
  }
  if (failure) throw failure
  log('五台电表验收通过')
} finally {
  for (const ws of sessions) ws.close()
}
