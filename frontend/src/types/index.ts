export interface ApiErrorVO {
  status: number
  message: string
}

export interface PageResult<T> {
  page: number
  size: number
  total: number
  records: T[]
}

export type Enabled = 0 | 1

export interface UserInfo {
  username: string
}
