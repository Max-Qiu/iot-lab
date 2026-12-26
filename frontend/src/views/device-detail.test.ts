// @vitest-environment happy-dom
import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { createApp, nextTick } from 'vue'
import { TestSocket } from '@/composables/test-socket'
import { AxiosError, AxiosHeaders } from 'axios'
import App from '@/App.vue'
import router from '@/router'
import request from '@/utils/request'

const adapter = request.defaults.adapter
const device = { id: 1, deviceName: '测试电表', enabled: 1, status: 'OFFLINE', consecutiveFailureCount: 2 }
const points = ['电压', '开关', '电流', '功率', '频率'].map((pointName, i) => ({
  id: i + 1,
  deviceId: 1,
  pointCode: 'CODE_' + i,
  pointName,
  enabled: i === 4 ? 0 : 1,
  functionCode: 3,
  registerAddress: i,
  unit: i === 0 ? 'V' : null,
  scaleFactor: 0.1,
  valueOffset: 0,
}))
const data: Record<string, unknown> = {
  '/devices/1': device,
  '/devices/1/points': points,
  '/devices/1/latest': [
    { pointId: 2, value: false, quality: 'GOOD' },
    { pointId: 3, value: 0, quality: 'GOOD' },
    {
      pointId: 1,
      value: 220.5,
      quality: 'STALE',
      lastQuality: 'BAD',
      failureType: 'TIMEOUT',
      failureReason: '电表无响应',
      collectedAt: '2026-12-22 09:00:00.010',
      lastAttemptAt: '2026-12-22 09:00:01.003',
    },
    { pointId: 4, value: null, quality: 'BAD', lastQuality: 'BAD' },
    { pointId: 5, value: null, quality: null },
  ],
  '/devices/2': { ...device, id: 2, deviceName: '空设备', status: 'UNKNOWN' },
  '/devices/2/points': [],
  '/devices/2/latest': [],
}

function frame(value: number) {
  return {
    type: 'device',
    device: { ...device, status: 'ONLINE' },
    points,
    latest: points.map((point) => ({ pointId: point.id, value, quality: 'GOOD', lastQuality: 'GOOD' })),
  }
}

let app: ReturnType<typeof createApp>
let root: HTMLElement
let failUrl: string | undefined
const row = (name: string) => Array.from(root.querySelectorAll('tr')).find((tr) => tr.textContent.includes(name))!
const refresh = () =>
  Array.from(root.querySelectorAll('button'))
    .find((el) => el.textContent.trim() === '刷新')!
    .click()

beforeEach(async () => {
  TestSocket.sockets = []
  vi.stubGlobal('WebSocket', TestSocket)
  failUrl = undefined
  request.defaults.adapter = async (config) => {
    const url = config.url!
    if (url === failUrl) throw new AxiosError('timeout', 'ECONNABORTED')
    return { config, data: data[url], status: 200, statusText: 'OK', headers: new AxiosHeaders() }
  }
  root = document.createElement('div')
  document.body.appendChild(root)
  app = createApp(App)
  await router.push('/devices/1')
  app.use(router)
  app.mount(root)
  await vi.waitFor(() => expect(root.textContent).toContain('220.5'))
})

afterEach(() => {
  app.unmount()
  vi.useRealTimers()
  vi.unstubAllGlobals()
  root.remove()
  request.defaults.adapter = adapter
})

it('按 ID 合并乱序点位，区分两个时间、过期保留值、失败和未采集', async () => {
  expect(root.textContent).toContain('设备离线')
  const voltage = row('电压')
  for (const text of [
    '220.5',
    'V',
    '上次有效值',
    '过期 STALE',
    '电表无响应',
    '2026-12-22 09:00:00.010',
    '2026-12-22 09:00:01.003',
    'FC03 / 0',
  ]) {
    expect(voltage.textContent).toContain(text)
  }
  expect(row('开关').querySelector('strong')?.textContent).toBe('false')
  expect(row('电流').querySelector('strong')?.textContent).toBe('0')
  expect(row('功率').textContent).toContain('失败 BAD')
  expect(row('频率').textContent).toContain('未采集')
  expect(row('频率').textContent).toContain('已停用')
  voltage.querySelector<HTMLElement>('.el-table__expand-icon')!.click()
  await vi.waitFor(() => expect(root.querySelector('dl')?.textContent).toContain('比例0.1'))
  const input = root.querySelector<HTMLInputElement>('input[placeholder="搜索点位名称或编码"]')!
  input.value = 'code_1'
  input.dispatchEvent(new Event('input', { bubbles: true }))
  await vi.waitFor(() => expect(row('电压')).toBeUndefined())
  expect(row('开关')).toBeDefined()
})

it('最新值故障时清除旧值并保留配置，恢复后允许重新刷新', async () => {
  failUrl = '/devices/1/latest'
  refresh()
  await vi.waitFor(() => expect(root.textContent).toContain('最新值读取失败'))
  expect(row('电压').textContent).toContain('不可用')
  expect(root.textContent).not.toContain('220.5')
  expect(row('频率').textContent).not.toContain('未采集')
  failUrl = undefined
  refresh()
  await vi.waitFor(() => expect(root.textContent).toContain('220.5'))
  expect(root.textContent).not.toContain('最新值读取失败')
})

it('配置请求失败可重试，切换设备不会沿用上台设备的点位', async () => {
  failUrl = '/devices/1/points'
  refresh()
  await vi.waitFor(() => expect(root.textContent).toContain('无法加载设备详情'))
  expect(root.textContent).not.toContain('220.5')
  failUrl = undefined
  refresh()
  await vi.waitFor(() => expect(root.textContent).toContain('220.5'))
  await router.push('/devices/2')
  await vi.waitFor(() => expect(root.textContent).toContain('暂无点位配置'))
  expect(TestSocket.sockets[0].closed).toBe(true)
  expect(TestSocket.sockets[1].url.search).toBe('?deviceId=2')
  expect(root.textContent).toContain('空设备')
  expect(root.textContent).not.toContain('220.5')
})

it('断线和超时均重连，忽略旧连接、错误设备及无效快照，收到新数据才恢复', async () => {
  vi.useFakeTimers()
  const [first] = TestSocket.sockets
  expect(first.url.search).toBe('?deviceId=1')
  first.push(frame(222))
  await nextTick()
  expect(row('电压').textContent).toContain('222')
  first.onerror?.()
  first.onclose?.()
  await nextTick()
  expect(root.textContent).toContain('正在自动重连')
  expect(row('电压').textContent).toContain('实时性未知')
  vi.advanceTimersByTime(1000)
  expect(TestSocket.sockets).toHaveLength(2)
  const second = TestSocket.sockets[1]
  first.push(frame(111))
  second.push({ ...frame(333), device: { id: 2 } })
  second.onmessage?.({ data: 'invalid' })
  await nextTick()
  expect(row('电压').textContent).toContain('222')
  expect(root.textContent).toContain('正在自动重连')
  second.push(frame(0))
  await nextTick()
  expect(root.textContent).toContain('实时更新中')
  expect(row('电压').querySelector('strong')?.textContent).toBe('0')
  second.push({ type: 'error', message: '实时数据暂不可用' })
  await nextTick()
  expect(root.textContent).toContain('实时数据暂不可用')
  expect(row('电压').textContent).not.toContain('正常 GOOD')
  vi.advanceTimersByTime(6000)
  expect(second.closed).toBe(true)
  vi.advanceTimersByTime(1000)
  expect(TestSocket.sockets).toHaveLength(3)
  TestSocket.sockets[2].close()
  vi.advanceTimersByTime(1999)
  expect(TestSocket.sockets).toHaveLength(3)
  vi.advanceTimersByTime(1)
  expect(TestSocket.sockets).toHaveLength(4)
  window.dispatchEvent(new Event('pagehide'))
  vi.advanceTimersByTime(60000)
  expect(TestSocket.sockets[3].closed).toBe(true)
  expect(TestSocket.sockets).toHaveLength(4)
  window.dispatchEvent(new Event('pageshow'))
  expect(TestSocket.sockets).toHaveLength(5)
})

it('手动刷新期间收到新快照，迟到的 HTTP 数据不会覆盖推送', async () => {
  refresh()
  TestSocket.sockets[0].push(frame(236))
  await vi.waitFor(() => expect(row('电压').textContent).toContain('236'))
  expect(root.textContent).not.toContain('220.5')
})
