import { onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import type { IotDeviceVO } from '@/api/device'
import type { IotPointVO } from '@/api/point'
import type { PointLatestVO } from '@/api/telemetry'

type Snapshot =
  | { type: 'overview'; devices: IotDeviceVO[] }
  | { type: 'device'; device: IotDeviceVO; points: IotPointVO[]; latest: PointLatestVO[] }
type Message = Snapshot | { type: 'error'; message: string }

export function useTelemetry(deviceId?: number) {
  const snapshot = shallowRef<Snapshot>()
  const problem = ref('')
  let socket: WebSocket | undefined
  let timer: number | undefined
  let delay = 1000
  let stopped = true

  function close() {
    window.clearTimeout(timer)
    const previous = socket
    socket = undefined
    previous?.close()
  }

  function retry() {
    close()
    if (stopped) return
    problem.value = '实时连接已断开，正在自动重连'
    timer = window.setTimeout(connect, delay)
    delay = Math.min(delay * 2, 30000)
  }

  // 仅凭握手成功不能证明数据恢复。超过 6 秒没有有效消息时主动重连。
  function armTimeout() {
    window.clearTimeout(timer)
    timer = window.setTimeout(retry, 6000)
  }

  function connect() {
    if (stopped || socket) return
    const url = new URL('/ws/telemetry', window.location.href)
    url.protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
    if (deviceId != null) url.searchParams.set('deviceId', String(deviceId))
    let current: WebSocket
    try {
      current = new WebSocket(url)
    } catch {
      retry()
      return
    }
    socket = current
    armTimeout()
    current.onclose = current.onerror = () => {
      if (current === socket) retry()
    }
    current.onmessage = (event) => {
      if (current !== socket) return
      let frame: Message
      try {
        frame = JSON.parse(event.data)
      } catch {
        return
      }
      if (frame?.type === 'error' && typeof frame.message === 'string') {
        problem.value = frame.message || '实时数据暂不可用'
      } else if (
        (deviceId == null && frame?.type === 'overview' && Array.isArray(frame.devices)) ||
        (deviceId != null &&
          frame?.type === 'device' &&
          frame.device?.id === deviceId &&
          Array.isArray(frame.points) &&
          Array.isArray(frame.latest) &&
          frame.points.every((point) => point?.deviceId === deviceId) &&
          frame.latest.length === frame.points.length &&
          frame.latest.every((reading, index) => reading?.pointId === frame.points[index].id))
      ) {
        snapshot.value = frame
        problem.value = ''
        delay = 1000
      } else {
        return
      }
      armTimeout()
    }
  }

  function pause() {
    stopped = true
    close()
    problem.value = '实时连接已暂停'
  }

  function resume() {
    if (!stopped || (deviceId != null && (!Number.isSafeInteger(deviceId) || deviceId < 1))) return
    stopped = false
    connect()
  }

  onMounted(() => {
    window.addEventListener('pagehide', pause)
    window.addEventListener('pageshow', resume)
    resume()
  })
  onBeforeUnmount(() => {
    window.removeEventListener('pagehide', pause)
    window.removeEventListener('pageshow', resume)
    pause()
  })
  return { snapshot, problem }
}
