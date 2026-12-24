// @vitest-environment happy-dom
import { createApp, nextTick } from 'vue'
import { AxiosError, AxiosHeaders, type InternalAxiosRequestConfig } from 'axios'
import { afterEach, expect, it, vi } from 'vitest'
import App from '@/App.vue'
import router from '@/router'
import request from '@/utils/request'

const adapter = request.defaults.adapter
const root = document.createElement('div')
let app: ReturnType<typeof createApp>

function reply(config: InternalAxiosRequestConfig, data: unknown, status = 200) {
  return { config, data, status, statusText: '', headers: new AxiosHeaders() }
}

const active = {
  id: 71,
  ruleId: 1,
  ruleName: '温度上限',
  severity: 'WARNING',
  deviceId: 6,
  deviceName: '温控器',
  pointId: 61,
  pointName: '温度',
  unit: '℃',
  status: 'ACTIVE',
  triggerValue: 81.5,
  triggeredAt: '2026-12-23T00:00:00.123Z',
  acknowledgedBy: null,
  acknowledgedAt: null,
  recoveredAt: null,
  recoveredValue: null,
}

function page(records: unknown[], total = records.length) {
  return { page: 1, size: 20, records, total }
}

async function mount() {
  document.body.appendChild(root)
  await router.push('/alarms?deviceId=6')
  app = createApp(App)
  app.use(router)
  app.mount(root)
}

function button(label: string) {
  return Array.from(document.querySelectorAll('button')).find((item) => item.textContent.trim() === label)!
}

afterEach(() => {
  app.unmount()
  root.remove()
  request.defaults.adapter = adapter
})

it('按设备加载，活动状态与确认独立，只有提交时才发起一次确认', async () => {
  let confirmed = false
  const calls: string[] = []
  request.defaults.adapter = async (config) => {
    calls.push(config.method + ' ' + config.url)
    if (config.method === 'post') {
      expect(JSON.parse(config.data)).toEqual({ acknowledgedBy: '小陈' })
      confirmed = true
      return reply(config, undefined, 204)
    }
    expect(config.params.deviceId).toBe(6)
    const event = confirmed ? { ...active, acknowledgedBy: '小陈', acknowledgedAt: '2026-12-23T01:00:00.789Z' } : active
    return reply(config, page([event]))
  }
  await mount()
  await vi.waitFor(() => expect(root.textContent).toContain('温度上限'))
  expect(root.textContent).toContain('2026-12-23 00:00:00.123')
  expect(root.querySelector('a[href="/devices/6"]')).toBeTruthy()
  button('确认').click()
  await vi.waitFor(() => expect(button('提交确认')?.disabled).toBe(true))
  button('取消').click()
  await nextTick()
  expect(calls).toEqual(['get /alarms'])
  button('确认').click()
  await vi.waitFor(() => expect(document.querySelector('#actor')).toBeTruthy())
  const input = document.querySelector<HTMLInputElement>('#actor')!
  input.value = ' 小陈 '
  input.dispatchEvent(new Event('input', { bubbles: true }))
  await nextTick()
  const form = input.closest('form')!
  form.dispatchEvent(new Event('submit', { cancelable: true }))
  form.dispatchEvent(new Event('submit', { cancelable: true }))
  await vi.waitFor(() => expect(root.textContent).toContain('已确认 · 小陈'))
  expect(root.querySelector('tbody')?.textContent).toContain('活动中')
  expect(root.textContent).toContain('2026-12-23 01:00:00.789')
  expect(calls).toEqual(['get /alarms', 'post /alarms/71/acknowledge', 'get /alarms'])
})

it('切换筛选取消旧查询，恢复值为零时仍显示，刷新失败可重试', async () => {
  let signal: AbortSignal | undefined
  let release: () => void = () => {}
  let count = 0
  request.defaults.adapter = async (config) => {
    count++
    expect(config.method).toBe('get')
    if (count === 1) {
      signal = config.signal as AbortSignal
      await new Promise<void>((resolve) => {
        release = resolve
      })
      return reply(config, page([active]))
    }
    expect(config.params.status).toBe('RECOVERED')
    if (count === 2)
      return reply(
        config,
        page([
          {
            ...active,
            ruleName: null,
            status: 'RECOVERED',
            recoveredAt: '2026-12-23T00:01:00.100Z',
            recoveredValue: 0,
          },
        ])
      )
    expect(config.params.acknowledged).toBe(false)
    if (count === 3) throw new AxiosError('Network Error', 'ERR_NETWORK')
    return reply(config, page([]))
  }
  await mount()
  await vi.waitFor(() => expect(signal).toBeDefined())
  button('已恢复').click()
  await vi.waitFor(() => expect(root.textContent).toContain('规则 #1'))
  expect(signal?.aborted).toBe(true)
  release()
  expect(root.querySelector('[data-label="恢复"]')?.textContent).toContain('0 ℃')
  const select = root.querySelector('select')!
  select.value = 'pending'
  select.dispatchEvent(new Event('change'))
  await vi.waitFor(() => expect(root.textContent).toContain('请检查 iot-server'))
  button('重新加载').click()
  await vi.waitFor(() => expect(root.textContent).toContain('暂无符合条件的告警事件'))
  expect(count).toBe(4)
})
