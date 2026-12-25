<template>
  <el-alert v-if="problem" :title="problem + '，页面数据可能已失效'" type="warning" show-icon :closable="false" />
  <span v-else class="status" :class="{ live }" role="status">{{ live ? '实时更新中' : '正在连接实时数据' }}</span>
</template>

<script setup lang="ts">
defineProps<{ live: boolean; problem: string }>()
</script>

<style scoped>
.status {
  font-size: 13px;
  color: var(--muted);
  display: inline-flex;
  align-items: center;
  gap: 7px;
}
.status::before {
  content: '';
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: currentColor;
}
.live {
  color: #08785b;
}
</style>
