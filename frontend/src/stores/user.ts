import { defineStore } from 'pinia'
import { ref } from 'vue'
import type { UserInfo } from '@/types'

// 仅保存展示信息，权限由后端校验。只读入口无需加载此 Store。
export const useUserStore = defineStore('user', () => {
  const userInfo = ref<UserInfo | null>(null)
  return { userInfo }
})
