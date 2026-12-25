<template>
  <aside :class="{ collapsed: isCollapsed }">
    <router-link to="/" class="logo" aria-label="IoT-Lab 首页">
      <img :src="logo" alt="" width="32" height="32" />
      <span v-if="!isCollapsed">IoT-Lab</span>
    </router-link>
    <el-menu
      :default-active="route.meta.activeMenu ?? route.path"
      :collapse="isCollapsed"
      :collapse-transition="false"
      router
      background-color="#101e35"
      text-color="#b9c6dc"
      active-text-color="#ffffff"
    >
      <el-menu-item v-for="item in menuList" :key="item.path" :index="item.path">
        <el-icon><component :is="item.meta.icon" /></el-icon>
        <template #title>{{ item.meta.title }}</template>
      </el-menu-item>
    </el-menu>
    <div v-if="!isCollapsed" class="protocol">Modbus TCP</div>
  </aside>
</template>

<script setup lang="ts">
import { useRoute, useRouter } from 'vue-router'

defineProps<{ isCollapsed: boolean }>()
const logo = import.meta.env.BASE_URL + 'favicon.svg'
const route = useRoute()
const router = useRouter()
// 详情页不设置图标，避免为同一设备生成额外菜单。
const menuList = router.getRoutes().filter((item) => item.meta.icon)
</script>

<style scoped>
aside {
  width: 216px;
  flex: none;
  display: flex;
  flex-direction: column;
  background: #101e35;
  color: white;
}
.collapsed {
  width: 64px;
}
.logo {
  display: flex;
  align-items: center;
  height: 64px;
  padding: 0 16px;
  gap: 12px;
  font-size: 21px;
  font-weight: 650;
  border-bottom: 1px solid #ffffff14;
}
.el-menu {
  flex: 1;
  overflow-y: auto;
  padding-top: 18px;
  border: 0;
}
.el-menu-item {
  height: 46px;
  margin: 0 10px 6px;
  border-radius: 8px;
}
.el-menu-item .el-icon {
  margin-right: 10px;
}
.collapsed .el-menu-item {
  margin-inline: 0;
  border-radius: 0;
}
.el-menu-item:hover {
  background: #1d3150;
}
.el-menu-item.is-active {
  background: var(--el-color-primary);
}
.protocol {
  margin: 20px;
  padding-top: 16px;
  border-top: 1px solid #ffffff1c;
  color: #93a6c4;
  font-size: 13px;
}
@media (max-width: 760px) {
  aside:not(.collapsed) {
    position: absolute;
    inset: 0 auto 0 0;
    z-index: 10;
  }
}
</style>
