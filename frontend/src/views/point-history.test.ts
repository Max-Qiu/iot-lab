// @vitest-environment happy-dom
import { expect, it, vi } from 'vitest'
import { createApp } from 'vue'
import { AxiosHeaders } from 'axios'
import App from '@/App.vue'
import router from '@/router'
import request from '@/utils/request'

vi.mock('@/components/history-chart.vue', () => ({ __esModule: true, default: { render: () => null } }))

it('历史页仅查询当前设备点位，切换时取消旧请求，支持自定义时间范围', async () => {
  const original = request.defaults.adapter
  let firstSignal: AbortSignal | undefined
  let finishFirst: () => void = () => {}
  const calls: string[] = []
  request.defaults.adapter = async (config) => {
    const url = config.url!
    calls.push(request.getUri(config))
    const reply = (data: unknown) => ({ config, data, status: 200, statusText: 'OK', headers: new AxiosHeaders() })
    if (url === '/devices/1') return reply({ id: 1, deviceName: '电表' })
    if (url === '/devices/1/points')
      return reply([
        { id: 101, pointName: '电压' },
        { id: 102, pointName: '电流' },
      ])
    if (url === '/points/101/history') {
      firstSignal = config.signal as AbortSignal
      await new Promise<void>((resolve) => {
        finishFirst = resolve
      })
      return reply({ page: 1, size: 1000, total: 0, records: [] })
    }
    return reply({
      page: 1,
      size: 1000,
      total: 1,
      records: [
        {
          pointId: 102,
          sampleId: '102-1',
          collectedAt: config.params.from,
          quality: 'BAD',
          failureReason: '读取超时',
          value: null,
        },
      ],
    })
  }
  const root = document.createElement('div')
  document.body.appendChild(root)
  const app = createApp(App)
  try {
    await router.push('/devices/1/history?point=999')
    app.use(router)
    app.mount(root)
    await vi.waitFor(() => expect(root.textContent).toContain('该点位不在当前设备中'))
    expect(calls.some((url) => url.includes('/history'))).toBe(false)
    await router.replace('/devices/1/history?point=101')
    await vi.waitFor(() => expect(firstSignal).toBeDefined())
    await router.replace('/devices/1/history?point=102')
    await vi.waitFor(() => expect(root.textContent).toContain('读取超时'))
    expect(firstSignal?.aborted).toBe(true)
    expect(calls.some((url) => url.includes('/collect-tasks'))).toBe(false)
    finishFirst()
    const [start, end] = Array.from(root.querySelectorAll<HTMLInputElement>('input[type=datetime-local]'))
    expect(start.getAttribute('aria-label')).toBe('开始时间')
    expect(end.getAttribute('aria-label')).toBe('结束时间')
    start.value = '2026-12-01T10:00'
    end.value = '2026-12-01T11:00'
    for (const input of [start, end]) input.dispatchEvent(new Event('input', { bubbles: true }))
    await vi.waitFor(() => expect(root.textContent).toContain('点击查询'))
    Array.from(root.querySelectorAll('button'))
      .find((el) => el.textContent.trim() === '查询')!
      .click()
    await vi.waitFor(() => expect(root.textContent).toContain('2026-12-01 10:00:00.000'))
    const params = new URL(calls[calls.length - 1], 'http://localhost').searchParams
    expect(params.get('from')).toBe('2026-12-01 10:00:00.000')
    expect(params.get('to')).toBe('2026-12-01 11:00:00.000')
    expect(root.textContent).not.toContain('暂无历史样本')
    expect(root.textContent).not.toContain('北京时间')
  } finally {
    finishFirst()
    app.unmount()
    root.remove()
    request.defaults.adapter = original
  }
})
