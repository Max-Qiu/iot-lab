<template>
  <config-list
    title="设备总览"
    subject="设备"
    :load="getDevices"
    :icon="Monitor"
    placeholder="搜索设备名称、编码或地址"
    :search-text="searchText"
  >
    <el-table-column prop="deviceName" label="设备名称" min-width="160" show-overflow-tooltip />
    <el-table-column prop="deviceCode" label="设备编码" min-width="150" show-overflow-tooltip />
    <el-table-column prop="deviceType" label="类型" min-width="100" />
    <el-table-column label="通信地址" min-width="180" show-overflow-tooltip>
      <template #default="{ row }">{{ row.host }}:{{ row.port }}</template>
    </el-table-column>
    <el-table-column prop="unitId" label="Unit ID" width="100" align="center" />
  </config-list>
</template>

<script setup lang="ts">
import { Monitor } from '@element-plus/icons-vue'
import ConfigList from '@/components/config-list.vue'
import { getDevices } from '@/api/device'
import type { IotDeviceVO } from '@/api/device'

function searchText(device: IotDeviceVO) {
  return `${device.deviceName} ${device.deviceCode} ${device.host}:${device.port}`
}
</script>
