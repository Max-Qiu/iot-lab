<template>
  <config-list
    title="采集任务"
    subject="任务"
    :load="getCollectTasks"
    :icon="Timer"
    placeholder="搜索任务名称或设备 ID"
    :search-text="searchText"
  >
    <el-table-column prop="taskName" label="任务名称" min-width="180" show-overflow-tooltip />
    <el-table-column prop="deviceId" label="设备 ID" min-width="110" align="center" />
    <el-table-column prop="intervalMs" label="采集周期 (ms)" min-width="140" align="center" />
    <el-table-column prop="timeoutMs" label="请求超时 (ms)" min-width="140" align="center" />
    <el-table-column prop="retryCount" label="重试次数" min-width="110" align="center" />
  </config-list>
</template>

<script setup lang="ts">
import { Timer } from '@element-plus/icons-vue'
import ConfigList from '@/components/config-list.vue'
import { getCollectTasks } from '@/api/collect-task'
import type { IotCollectTaskVO } from '@/api/collect-task'

function searchText(task: IotCollectTaskVO) {
  return `${task.taskName} ${task.deviceId}`
}
</script>
