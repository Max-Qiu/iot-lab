<template>
  <section>
    <div class="toolbar">
      <div>
        <h1>{{ title }}</h1>
        <p class="hint">{{ updatedAt ? '上次刷新 ' + updatedAt : '查看' + subject + '配置与启用状态' }}</p>
      </div>
      <el-button type="primary" :icon="Refresh" :loading="loading" @click="reload">刷新</el-button>
    </div>
    <slot name="status" />
    <div class="stats">
      <article v-for="item in stats" :key="item.label" :class="item.color">
        <el-icon><component :is="item.icon" /></el-icon>
        <div>
          <span>{{ item.label }}</span>
          <strong>{{ rows ? item.count : '—' }}</strong>
        </div>
      </article>
    </div>
    <div class="panel">
      <div class="toolbar">
        <h2>{{ subject }}列表</h2>
        <el-input
          v-model="keyword"
          :aria-label="placeholder"
          :disabled="!rows?.length"
          :placeholder="placeholder"
          :prefix-icon="Search"
          clearable
        />
      </div>
      <div v-if="failure" role="alert" class="failure">
        <el-icon><Connection /></el-icon>
        <h3>无法加载{{ subject }}列表</h3>
        <p>{{ failure }}</p>
        <el-button :icon="Refresh" @click="reload">重新加载</el-button>
      </div>
      <el-table v-else v-loading="loading" :data="filtered" row-key="id">
        <slot />
        <el-table-column label="启用状态" width="120" align="center">
          <template #default="{ row }">
            <el-tag :type="row.enabled ? 'success' : 'info'" effect="light" round>
              {{ row.enabled ? '已启用' : '已停用' }}
            </el-tag>
          </template>
        </el-table-column>
        <template #empty>
          <el-empty
            v-if="!loading"
            :image-size="86"
            :description="rows?.length ? '没有匹配的' + subject : '暂无' + subject + '配置'"
          />
        </template>
      </el-table>
    </div>
  </section>
</template>

<script setup lang="ts" generic="T extends { id: number; enabled: Enabled }">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import type { Component } from 'vue'
import { CircleCheck, Connection, Refresh, Search, VideoPause } from '@element-plus/icons-vue'
import type { Enabled } from '@/types'
import { errorMessage } from '@/utils/request'

const props = defineProps<{
  title: string
  subject: string
  icon: Component
  load: () => Promise<T[]>
  snapshot?: T[]
  placeholder: string
  searchText: (row: T) => string
}>()

// 未拿到配置时显示破折号，避免将请求失败误报为设备数为零。
const rows = shallowRef<T[] | null>(null)
const keyword = ref('')
const loading = ref(false)
const failure = ref('')
const updatedAt = ref('')

const stats = computed(() => {
  const total = rows.value?.length ?? 0
  const enabled = rows.value?.filter((item) => item.enabled === 1).length ?? 0
  return [
    { label: props.subject + '总数', count: total, icon: props.icon, color: 'blue' },
    { label: '已启用', count: enabled, icon: CircleCheck, color: 'green' },
    { label: '已停用', count: total - enabled, icon: VideoPause, color: 'gray' },
  ]
})

const filtered = computed(() => {
  const query = keyword.value.trim().toLowerCase()
  return rows.value?.filter((item) => props.searchText(item).toLowerCase().includes(query)) ?? []
})

function display(data: T[]) {
  rows.value = data
  failure.value = ''
  updatedAt.value = new Date().toLocaleString('zh-CN', { hour12: false })
}

watch(
  () => props.snapshot,
  (data) => {
    if (data) {
      display(data)
      loading.value = false
    }
  }
)

async function reload() {
  if (loading.value) return
  const previous = props.snapshot
  loading.value = true
  failure.value = ''
  try {
    const data = await props.load()
    if (props.snapshot !== previous) return
    if (!Array.isArray(data)) throw new Error('列表响应格式错误')
    display(data)
  } catch (error) {
    if (props.snapshot !== previous) return
    rows.value = null
    updatedAt.value = ''
    failure.value = errorMessage(error)
  } finally {
    if (props.snapshot === previous) loading.value = false
  }
}

onMounted(reload)
</script>

<style scoped>
section {
  max-width: 1540px;
  margin: auto;
}
.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
h1 {
  font-size: 24px;
  font-weight: 650;
}
.hint {
  font-size: 13px;
  margin-top: 4px;
  color: var(--muted);
}
.el-button {
  height: 36px;
}
.stats {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 18px;
  margin: 22px 0;
}
article,
.panel {
  background: white;
  border: 1px solid var(--line);
  border-radius: 12px;
  box-shadow: 0 2px 5px #142a4f03;
}
article {
  display: flex;
  gap: 16px;
  padding: 20px 24px;
  align-items: center;
  color: var(--muted);
}
article .el-icon,
.failure .el-icon {
  border-radius: 12px;
  width: 48px;
  height: 48px;
  font-size: 24px;
}
.blue .el-icon {
  background: #eef4ff;
  color: #2463eb;
}
.green .el-icon {
  background: #e5f8f2;
  color: #089573;
}
.gray .el-icon {
  background: #f0f3f8;
  color: #72819a;
}
strong {
  display: block;
  font-size: 26px;
  line-height: 1.25;
  margin-top: 4px;
  color: #182942;
}
.panel {
  overflow: hidden;
}
.panel .toolbar {
  padding: 18px 20px;
}
h2 {
  font-size: 17px;
  flex-shrink: 0;
}
.el-input {
  width: 270px;
  height: 36px;
}
.failure {
  border-top: 1px solid var(--line);
  text-align: center;
  padding: 54px 16px;
  line-height: 1.6;
  font-size: 14px;
  color: var(--muted);
}
.failure .el-icon {
  color: #5877a4;
  background: #f0f5fb;
  width: 58px;
  height: 58px;
  font-size: 30px;
  border-radius: 50%;
}
h3 {
  font-size: 16px;
  color: #293e5c;
  margin: 14px 0 4px;
}
.failure .el-button {
  margin-top: 20px;
}
@media (max-width: 850px) {
  .stats {
    gap: 8px;
    margin: 16px 0;
  }
  article {
    padding: 12px;
    gap: 8px;
    font-size: 13px;
  }
  article .el-icon {
    display: none;
  }
}
@media (max-width: 600px) {
  .panel .toolbar {
    align-items: stretch;
    flex-direction: column;
    padding: 12px;
  }
  .el-input {
    width: 100%;
  }
  h1 {
    font-size: 20px;
  }
  .hint {
    font-size: 12px;
  }
  strong {
    font-size: 22px;
  }
  article {
    padding: 10px 6px;
    justify-content: center;
    text-align: center;
    font-size: 12px;
  }
}
</style>
