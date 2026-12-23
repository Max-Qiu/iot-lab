<template>
  <el-tag v-if="status === 'ONLINE'" type="success">在线</el-tag>
  <el-tag v-else-if="status === 'OFFLINE'" type="danger">离线</el-tag>
  <el-tag v-else type="info">未知</el-tag>
</template>

<script setup lang="ts">
import type { IotDeviceVO } from '@/api/device'

defineProps<{ status: IotDeviceVO['status'] }>()
</script>
