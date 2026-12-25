<template>
  <header class="header-container">
    <el-button
      text
      :aria-label="isCollapsed ? '展开菜单' : '收起菜单'"
      :icon="isCollapsed ? Expand : Fold"
      @click="$emit('toggle-collapse')"
    />
    <el-breadcrumb :separator-icon="ArrowRight">
      <el-breadcrumb-item class="parent">监控中心</el-breadcrumb-item>
      <el-breadcrumb-item>{{ route.meta.title }}</el-breadcrumb-item>
    </el-breadcrumb>
    <span class="mode">
      <el-icon><View /></el-icon>
      {{ route.name === 'Alarms' ? '设备只读' : '只读模式' }}
    </span>
  </header>
</template>

<script setup lang="ts">
import { useRoute } from 'vue-router'
import { Expand, Fold, ArrowRight, View } from '@element-plus/icons-vue'

defineProps<{ isCollapsed: boolean }>()
defineEmits<{ 'toggle-collapse': [] }>()
const route = useRoute()
</script>

<style scoped>
.header-container {
  display: flex;
  align-items: center;
  height: 64px;
  gap: 16px;
  padding: 0 28px 0 16px;
  background: white;
  border-bottom: 1px solid var(--line);
}
.el-button {
  font-size: 19px;
  color: #516381;
}
.mode {
  margin-left: auto;
  color: #586b86;
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 13px;
}
.mode .el-icon {
  font-size: 17px;
}
@media (max-width: 600px) {
  .parent {
    display: none;
  }
  .header-container {
    padding: 0 12px 0 4px;
    gap: 6px;
  }
}
</style>
