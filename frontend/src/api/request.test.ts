import { afterEach, describe, expect, it } from 'vitest'
import { AxiosError, AxiosHeaders } from 'axios'
import type { InternalAxiosRequestConfig } from 'axios'
import { getDevice, getDevices } from './device'
import { getDevicePoints } from './point'
import { getCollectTasks } from './collect-task'
import { getDeviceLatest, getPointHistory } from './telemetry'
import request, { errorMessage } from '@/utils/request'

const adapter = request.defaults.adapter
afterEach(() => {
  request.defaults.adapter = adapter
})

function reply(config: InternalAxiosRequestConfig, data: unknown, status = 200) {
  return { config, data, status, statusText: '', headers: new AxiosHeaders() }
}

describe('只读查询契约', () => {
  it('列表和最新值使用 GET，请求只包含一个 /api 前缀', async () => {
    const urls: string[] = []
    request.defaults.adapter = async (config) => {
      expect(config.method).toBe('get')
      urls.push(request.getUri(config))
      return reply(config, [])
    }
    expect(await getDevices()).toEqual([])
    expect(await getCollectTasks()).toEqual([])
    await getDevice(12)
    expect(await getDevicePoints(12)).toEqual([])
    expect(await getDeviceLatest(12)).toEqual([])
    expect(urls).toEqual([
      '/api/devices',
      '/api/collect-tasks',
      '/api/devices/12',
      '/api/devices/12/points',
      '/api/devices/12/latest',
    ])
  })

  it('保留布尔值、零值和无数据点位', async () => {
    const result = [{ value: false }, { value: 0 }, { value: null }]
    request.defaults.adapter = async (config) => reply(config, result)
    expect(await getDeviceLatest(12)).toEqual(result)
  })

  it('历史查询保留毫秒、时区偏移和分页对象', async () => {
    const params = { from: '2026-01-01T08:00:00.001+08:00', to: '2026-01-01T08:01:00.001+08:00', page: 2, size: 50 }
    const result = { page: 2, size: 50, records: [], total: 12 }
    request.defaults.adapter = async (config) => {
      const url = new URL(request.getUri(config), 'http://localhost')
      expect(config.method).toBe('get')
      expect(url.pathname).toBe('/api/points/101/history')
      expect(url.searchParams.get('from')).toBe(params.from)
      expect(url.searchParams.get('to')).toBe(params.to)
      expect(url.searchParams.get('page')).toBe('2')
      expect(url.searchParams.get('size')).toBe('50')
      return reply(config, result)
    }
    expect(await getPointHistory(101, params)).toEqual(result)
  })

  it('保留服务端的错误信息，不将 503 转成空数组', async () => {
    request.defaults.adapter = async (config) => {
      const response = reply(config, { status: 503, message: '最新值存储暂不可用' }, 503)
      throw new AxiosError('503', 'ERR_BAD_RESPONSE', config, undefined, response)
    }
    await expect(getDeviceLatest(12).catch(errorMessage)).resolves.toBe('最新值存储暂不可用')
  })

  it('区分超时和服务不可达', () => {
    expect(errorMessage(new AxiosError('timeout', 'ECONNABORTED'))).toContain('超时')
    expect(errorMessage(new AxiosError('Network Error', 'ERR_NETWORK'))).toContain('iot-server')
  })
})
