// 设备时间不带后缀，点位时间以 Z 结尾。两者均为 UTC，保留毫秒并避免浏览器按本地时区转换。
export function formatUtc(time?: string | null) {
  return time?.replace('T', ' ').replace(/Z$/, '') ?? '—'
}
