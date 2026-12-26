// @vitest-environment happy-dom
import { expect, it, vi } from 'vitest'
import { createApp } from 'vue'
import { AxiosError, AxiosHeaders } from 'axios'
import App from '@/App.vue'
import { TestSocket } from '@/composables/test-socket'
import router from '@/router'
import request from '@/utils/request'

it('只读入口支持加载失败后重试、搜索、刷新和切换任务列表', async () => {
  TestSocket.sockets = []
  vi.stubGlobal('WebSocket', TestSocket)
  const originalAdapter = request.defaults.adapter
  const calls: string[] = []
  request.defaults.adapter = async (config) => {
    const url = request.getUri(config)
    calls.push(`${config.method} ${url}`)
    if (calls.length === 1) throw new AxiosError('Network Error', 'ERR_NETWORK')

    const recovered = calls.length > 2
    const data =
      url === '/api/devices'
        ? [
            {
              id: 1,
              deviceName: '一号电表',
              deviceCode: 'METER_A',
              host: '127.0.0.1',
              port: 1502,
              unitId: 1,
              enabled: 1,
              deviceType: 'METER',
              status: recovered ? 'ONLINE' : 'OFFLINE',
              lastSeenAt: '2026-01-01 01:02:03.456',
              lastSuccessAt: '2026-01-01 01:02:00.123',
              consecutiveFailureCount: recovered ? 0 : 2,
              lastError: recovered ? null : 'TIMEOUT 读取超时',
            },
            {
              id: 2,
              deviceName: '二号电表',
              deviceCode: 'METER_B',
              host: '127.0.0.1',
              port: 1503,
              unitId: 2,
              enabled: 0,
              deviceType: 'METER',
              status: 'UNKNOWN',
              lastSeenAt: null,
              lastSuccessAt: null,
              consecutiveFailureCount: 0,
              lastError: null,
            },
          ]
        : [{ id: 10, taskName: '电压采集', deviceId: 1, intervalMs: 1000, timeoutMs: 2000, retryCount: 1, enabled: 1 }]
    return { config, data, status: 200, statusText: 'OK', headers: new AxiosHeaders() }
  }
  const root = document.createElement('div')
  document.body.appendChild(root)
  const app = createApp(App)
  const button = (name: string) =>
    Array.from(root.querySelectorAll('button')).find((el) => el.textContent.trim() === name)!
  const counts = () => Array.from(root.querySelectorAll('article strong'), (el) => el.textContent)
  try {
    app.use(router)
    await router.isReady()
    app.mount(root)
    await vi.waitFor(() => expect(root.textContent).toContain('无法加载设备列表'))
    expect(counts()).toEqual(['—', '—', '—'])
    button('重新加载').click()
    await vi.waitFor(() => expect(root.textContent).toContain('一号电表'))
    expect(root.querySelector('a[href="/devices/1"]')?.textContent.trim()).toBe('一号电表')
    expect(counts()).toEqual(['2', '1', '1'])
    expect(root.textContent).toContain('离线')
    expect(root.textContent).toContain('未知')
    expect(root.textContent).toContain('2026-01-01 01:02:00.123')
    expect(root.textContent).toContain('2026-01-01 01:02:03.456')
    expect(root.textContent).toContain('2 次')
    expect(root.textContent).toContain('TIMEOUT 读取超时')
    const input = root.querySelector('input')!
    input.value = 'meter_b'
    input.dispatchEvent(new Event('input', { bubbles: true }))
    await vi.waitFor(() => expect(root.textContent).not.toContain('一号电表'))
    expect(root.textContent).toContain('二号电表')
    input.value = ''
    input.dispatchEvent(new Event('input', { bubbles: true }))
    button('刷新').click()
    await vi.waitFor(() => expect(root.textContent).toContain('在线'))
    expect(root.textContent).not.toContain('TIMEOUT')
    expect(root.textContent).not.toContain('离线')
    const [socket] = TestSocket.sockets
    expect(socket.url.pathname + socket.url.search).toBe('/ws/telemetry')
    socket.push({ type: 'overview', devices: [{ id: 1, deviceName: '实时电表', deviceCode: 'METER_A', enabled: 1 }] })
    await vi.waitFor(() => expect(root.textContent).toContain('实时电表'))
    expect(counts()).toEqual(['1', '1', '0'])
    const taskLink = Array.from(root.querySelectorAll<HTMLElement>('[role="menuitem"]')).find((el) =>
      el.textContent.includes('采集任务')
    )
    taskLink!.click()
    await vi.waitFor(() => expect(root.textContent).toContain('电压采集'))
    expect(router.currentRoute.value.path).toBe('/collect-tasks')
    expect(socket.closed).toBe(true)
    expect(calls).toEqual(['get /api/devices', 'get /api/devices', 'get /api/devices', 'get /api/collect-tasks'])
  } finally {
    app.unmount()
    vi.unstubAllGlobals()
    root.remove()
    request.defaults.adapter = originalAdapter
  }
})
