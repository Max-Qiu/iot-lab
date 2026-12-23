<template>
  <config-list
    title="设备总览"
    subject="设备"
    :load="getDevices"
    :snapshot="snapshot?.type === 'overview' ? snapshot.devices : undefined"
    :icon="Monitor"
    placeholder="搜索设备名称、编码或地址"
    :search-text="searchText"
  >
    <template #status>
      <telemetry-status :live="!!snapshot" :problem="problem" />
    </template>
    <el-table-column label="设备名称 / 编码" min-width="158" show-overflow-tooltip>
      <template #default="{ row }">
        <router-link class="device-link" :to="{ name: 'DeviceDetail', params: { id: row.id } }">
          {{ row.deviceName }}
        </router-link>
        <span class="secondary">{{ row.deviceCode }}</span>
      </template>
    </el-table-column>
    <el-table-column label="通信状态" width="114" align="center">
      <template #default="{ row }">
        <device-status :status="row.status" />
      </template>
    </el-table-column>
    <el-table-column label="最近成功采集 / 响应 (UTC)" width="240">
      <template #default="{ row }">
        <div>{{ formatUtc(row.lastSuccessAt) }}</div>
        <span class="secondary">{{ formatUtc(row.lastSeenAt) }}</span>
      </template>
    </el-table-column>
    <el-table-column label="连续失败" min-width="140" show-overflow-tooltip>
      <template #default="{ row }">
        <div>{{ row.consecutiveFailureCount }} 次</div>
        <span v-if="row.lastError" class="error">{{ row.lastError }}</span>
      </template>
    </el-table-column>
    <el-table-column label="通信地址" min-width="176" show-overflow-tooltip>
      <template #default="{ row }">
        <div>{{ row.host }}:{{ row.port }}</div>
        <span class="secondary">{{ row.deviceType }} · Unit ID {{ row.unitId }}</span>
      </template>
    </el-table-column>
  </config-list>
</template>

<script setup lang="ts">
import { Monitor } from '@element-plus/icons-vue'
import ConfigList from '@/components/config-list.vue'
import DeviceStatus from '@/components/device-status.vue'
import TelemetryStatus from '@/components/telemetry-status.vue'
import { useTelemetry } from '@/composables/use-telemetry'
import { getDevices } from '@/api/device'
import type { IotDeviceVO } from '@/api/device'
import { formatUtc } from '@/utils/time'

const { snapshot, problem } = useTelemetry()

function searchText(device: IotDeviceVO) {
  return `${device.deviceName} ${device.deviceCode} ${device.host}:${device.port}`
}
</script>

<style scoped>
.device-link {
  display: block;
  color: var(--el-color-primary);
  font-weight: 600;
}
.device-link:hover {
  text-decoration: underline;
}
.secondary {
  font-size: 13px;
  color: var(--muted);
}
.error {
  color: #b53333;
  font-size: 13px;
}
</style>
