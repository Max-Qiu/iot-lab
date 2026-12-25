/** 由测试用例控制消息和断线时机，避免单元测试连接本机的开发服务。 */
export class TestSocket {
  static sockets: TestSocket[] = []
  onmessage?: (event: { data: string }) => void
  onclose?: () => void
  onerror?: () => void
  closed = false

  constructor(readonly url: URL) {
    TestSocket.sockets.push(this)
  }

  push(data: unknown) {
    this.onmessage?.({ data: JSON.stringify(data) })
  }

  close() {
    this.closed = true
    this.onclose?.()
  }
}
