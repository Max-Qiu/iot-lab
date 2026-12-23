import { createRouter, createWebHistory } from 'vue-router'
import type { RouteRecordRaw } from 'vue-router'
import type { Component } from 'vue'
import { Monitor, Timer } from '@element-plus/icons-vue'

declare module 'vue-router' {
  interface RouteMeta {
    title?: string
    icon?: Component
    activeMenu?: string
  }
}

// 本地只读入口。登录和写操作需要服务端先提供鉴权与授权。
const routes: RouteRecordRaw[] = [
  {
    path: '/',
    component: () => import('@/layout/index.vue'),
    redirect: '/devices',
    children: [
      {
        path: 'devices',
        name: 'Devices',
        component: () => import('@/views/dashboard.vue'),
        meta: { title: '设备总览', icon: Monitor },
      },
      {
        path: 'devices/:id([1-9]\\d*)',
        name: 'DeviceDetail',
        component: () => import('@/views/device-detail.vue'),
        meta: { title: '设备详情', activeMenu: '/devices' },
      },
      {
        path: 'devices/:id([1-9]\\d*)/history',
        name: 'PointHistory',
        component: () => import('@/views/point-history.vue'),
        meta: { title: '历史曲线', activeMenu: '/devices' },
      },
      {
        path: 'collect-tasks',
        name: 'CollectTasks',
        component: () => import('@/views/collect-tasks.vue'),
        meta: { title: '采集任务', icon: Timer },
      },
    ],
  },
  {
    path: '/:pathMatch(.*)*',
    name: 'NotFound',
    component: () => import('@/views/error/404.vue'),
    meta: { title: '页面不存在' },
  },
]

const router = createRouter({
  history: createWebHistory(),
  routes,
  scrollBehavior: () => ({ left: 0, top: 0 }),
})

router.afterEach((to) => {
  document.title = to.meta.title ? `${to.meta.title} · IoT-Lab` : 'IoT-Lab'
})

export default router
