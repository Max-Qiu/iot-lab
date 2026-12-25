<template>
  <section>
    <div class="toolbar">
      <router-link to="/devices" class="back">
        <el-icon><ArrowLeft /></el-icon>
        设备总览
      </router-link>
      <span v-if="updatedAt" class="hint">上次刷新 {{ updatedAt }}</span>
      <router-link v-if="device" :to="{ name: 'Alarms', query: { deviceId: id } }" class="history">
        <el-icon><Bell /></el-icon>
        告警事件
      </router-link>
      <router-link v-if="device && points.length" :to="{ name: 'PointHistory', params: { id } }" class="history">
        <el-icon><TrendCharts /></el-icon>
        历史曲线
      </router-link>
      <el-button type="primary" :icon="Refresh" :loading="loading" @click="reload">刷新</el-button>
    </div>
    <telemetry-status :live="!!snapshot" :problem="problem" />
    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <el-skeleton v-else-if="!device" :rows="5" animated />
    <template v-else>
      <div class="summary panel">
        <div>
          <div class="identity">
            <h1>{{ device.deviceName }}</h1>
            <device-status :status="device.status" />
            <el-tag v-if="!device.enabled" type="info">已停用</el-tag>
          </div>
          <p>
            {{ device.deviceCode }} · {{ device.deviceType }} · {{ device.host }}:{{ device.port }} · Unit ID
            {{ device.unitId }}
          </p>
        </div>
        <div>
          <span>最近成功采集 (UTC)</span>
          <p>{{ formatUtc(device.lastSuccessAt) }}</p>
        </div>
        <div>
          <span>最近有效响应 (UTC)</span>
          <p>{{ formatUtc(device.lastSeenAt) }}</p>
        </div>
      </div>
      <el-alert
        v-if="device.status === 'OFFLINE'"
        type="error"
        :closable="false"
        show-icon
        :title="'设备离线，连续通信失败 ' + device.consecutiveFailureCount + ' 次，保留值可能已失效。'"
        :description="device.lastError ?? undefined"
      />
      <div class="panel">
        <div class="filters">
          <h2>
            点位列表
            <span>{{ rows.length }}</span>
          </h2>
          <el-select v-model="quality" aria-label="按质量筛选" :disabled="!!latestError || !rows.length">
            <el-option label="全部质量" value="all" />
            <el-option v-for="(item, key) in qualities" :key="key" :label="item.label" :value="key" />
          </el-select>
          <el-input
            v-model="keyword"
            aria-label="搜索点位名称或编码"
            placeholder="搜索点位名称或编码"
            :prefix-icon="Search"
            :disabled="!rows.length"
            clearable
          />
        </div>
        <el-alert
          v-if="latestError"
          type="warning"
          show-icon
          :closable="false"
          title="最新值读取失败，当前仅显示点位配置"
          :description="latestError"
        />
        <el-table v-loading="loading" :data="filtered" row-key="id">
          <el-table-column type="expand" width="44">
            <template #default="{ row }">
              <dl>
                <div>
                  <dt>点位 ID</dt>
                  <dd>{{ row.id }}</dd>
                </div>
                <div>
                  <dt>采集任务</dt>
                  <dd>{{ row.collectTaskId == null ? '仅手动试读' : '#' + row.collectTaskId }}</dd>
                </div>
                <div>
                  <dt>字节序</dt>
                  <dd>{{ row.byteOrder ?? '—' }}</dd>
                </div>
                <div>
                  <dt>比例</dt>
                  <dd>{{ row.scaleFactor ?? '—' }}</dd>
                </div>
                <div>
                  <dt>偏移量</dt>
                  <dd>{{ row.valueOffset ?? '—' }}</dd>
                </div>
                <div>
                  <dt>工程单位</dt>
                  <dd>{{ row.unit ?? '—' }}</dd>
                </div>
                <div>
                  <dt>读写属性</dt>
                  <dd>{{ row.writable ? '可写' : '只读' }}</dd>
                </div>
              </dl>
            </template>
          </el-table-column>
          <el-table-column label="点位名称 / 编码" min-width="156">
            <template #default="{ row }">
              <router-link
                class="history"
                :to="{ name: 'PointHistory', params: { id }, query: { point: row.id } }"
                :title="'查看' + row.pointName + '历史曲线'"
              >
                {{ row.pointName }}
                <el-icon><TrendCharts /></el-icon>
              </router-link>
              <span class="secondary">{{ row.pointCode }}</span>
            </template>
          </el-table-column>
          <el-table-column label="最新有效值" min-width="136">
            <template #default="{ row }">
              <template v-if="row.reading?.value != null">
                <strong>{{ row.reading.value }}</strong>
                {{ row.unit }}
                <div v-if="problem || row.reading.quality !== 'GOOD'" class="secondary">上次有效值</div>
              </template>
              <span v-else>—</span>
            </template>
          </el-table-column>
          <el-table-column label="数据质量" min-width="166">
            <template #default="{ row }">
              <span v-if="latestError" class="secondary">不可用</span>
              <el-tag v-else-if="problem && row.state === 'GOOD'" type="warning">实时性未知</el-tag>
              <template v-else>
                <el-tag :type="row.badge.type">{{ row.badge.label }}</el-tag>
                <div v-if="row.reading?.lastQuality === 'BAD'" class="reason">
                  {{ row.reading.failureType }} {{ row.reading.failureReason || '最近采集失败' }}
                </div>
              </template>
            </template>
          </el-table-column>
          <el-table-column label="有效值更新 / 最近尝试 (UTC)" width="246">
            <template #default="{ row }">
              <div>{{ formatUtc(row.reading?.collectedAt) }}</div>
              <span class="secondary">{{ formatUtc(row.reading?.lastAttemptAt) }}</span>
            </template>
          </el-table-column>
          <el-table-column label="功能码 / 地址" min-width="140">
            <template #default="{ row }">
              <div>FC0{{ row.functionCode }} / {{ row.registerAddress }}</div>
              <span class="secondary">{{ row.dataType }}</span>
            </template>
          </el-table-column>
          <el-table-column label="启用状态" width="108" align="center">
            <template #default="{ row }">
              <el-tag :type="row.enabled ? 'success' : 'info'" round>{{ row.enabled ? '已启用' : '已停用' }}</el-tag>
            </template>
          </el-table-column>
          <template #empty>
            <el-empty :image-size="86" :description="rows.length ? '没有匹配的点位' : '暂无点位配置'" />
          </template>
        </el-table>
      </div>
    </template>
  </section>
</template>

<script setup lang="ts">
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ArrowLeft, Bell, Refresh, Search, TrendCharts } from '@element-plus/icons-vue'
import DeviceStatus from '@/components/device-status.vue'
import TelemetryStatus from '@/components/telemetry-status.vue'
import { useTelemetry } from '@/composables/use-telemetry'
import { getDevice, type IotDeviceVO } from '@/api/device'
import { getDevicePoints, type IotPointVO } from '@/api/point'
import { getDeviceLatest, type PointLatestVO } from '@/api/telemetry'
import { errorMessage } from '@/utils/request'
import { formatUtc } from '@/utils/time'

const qualities = {
  GOOD: { label: '正常 GOOD', type: 'success' },
  BAD: { label: '失败 BAD', type: 'danger' },
  STALE: { label: '过期 STALE', type: 'warning' },
  none: { label: '未采集', type: 'info' },
} as const
const id = Number(useRoute().params.id)
const { snapshot, problem } = useTelemetry(id)
const device = shallowRef<IotDeviceVO>()
const points = shallowRef<IotPointVO[]>([])
const latest = shallowRef<PointLatestVO[]>([])
const loading = ref(false)
const error = ref('')
const latestError = ref('')
const updatedAt = ref('')
const keyword = ref('')
const quality = ref('all')

// 两个接口的排序可能不同，以点位配置为准，保留停用或没有样本的点位。
const rows = computed(() => {
  const byId = new Map(latest.value.map((item) => [item.pointId, item]))
  return points.value.map((point) => {
    const reading = byId.get(point.id)
    const state = reading?.quality ?? 'none'
    return { ...point, reading, state, badge: qualities[state] }
  })
})
const filtered = computed(() => {
  const search = keyword.value.trim().toLowerCase()
  return rows.value.filter(
    (row) =>
      (quality.value === 'all' || row.state === quality.value) &&
      `${row.pointName} ${row.pointCode}`.toLowerCase().includes(search)
  )
})

watch(snapshot, (frame) => {
  if (frame?.type !== 'device') return
  device.value = frame.device
  points.value = frame.points
  latest.value = frame.latest
  error.value = ''
  latestError.value = ''
  loading.value = false
  updatedAt.value = new Date().toLocaleTimeString('zh-CN', { hour12: false })
})

async function reload() {
  if (loading.value) return
  if (!Number.isSafeInteger(id)) {
    error.value = '设备 ID 超出可用范围'
    return
  }
  // HTTP 查询期间若收到完整快照，丢弃迟到的旧响应。
  const previous = snapshot.value
  loading.value = true
  error.value = ''
  try {
    const [info, config, readings] = await Promise.allSettled([getDevice(id), getDevicePoints(id), getDeviceLatest(id)])
    if (previous !== snapshot.value) return
    if (info.status === 'rejected') throw info.reason
    if (config.status === 'rejected') throw config.reason
    if (info.value.id !== id || !Array.isArray(config.value)) throw new Error()
    device.value = info.value
    points.value = config.value
    if (readings.status === 'fulfilled' && Array.isArray(readings.value)) {
      latest.value = readings.value
      latestError.value = ''
    } else {
      // 不把上次刷新的读数继续标为正常，也不把存储故障展示为未采集。
      latest.value = []
      quality.value = 'all'
      latestError.value = readings.status === 'rejected' ? errorMessage(readings.reason) : '最新值响应格式错误'
    }
    updatedAt.value = new Date().toLocaleTimeString('zh-CN', { hour12: false })
  } catch (cause) {
    device.value = undefined
    updatedAt.value = ''
    error.value = '无法加载设备详情，' + errorMessage(cause)
  } finally {
    if (previous === snapshot.value) loading.value = false
  }
}

onMounted(reload)
</script>

<style scoped>
section {
  max-width: 1540px;
  margin: auto;
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 18px;
}
.toolbar,
.filters,
.identity,
.back,
.summary {
  display: flex;
  align-items: center;
  gap: 12px;
}
.back,
.history {
  color: var(--el-color-primary);
  gap: 5px;
}
.back {
  margin-right: auto;
}
.history {
  display: flex;
  align-items: center;
}
.history:hover {
  text-decoration: underline;
}
.panel {
  background: white;
  border: 1px solid var(--line);
  border-radius: 12px;
  overflow: hidden;
}
.summary {
  flex-wrap: wrap;
  gap: 18px 36px;
  padding: 22px;
  overflow-wrap: anywhere;
}
.summary > div:first-child,
h2 {
  margin-right: auto;
}
.summary p {
  margin-top: 6px;
}
.summary > div > span,
.hint,
.secondary,
dt,
h2 span {
  color: var(--muted);
  font-size: 13px;
}
h1 {
  font-size: 22px;
}
h2 {
  font-size: 17px;
  white-space: nowrap;
}
.filters {
  padding: 18px 20px;
}
.el-select {
  width: 138px;
}
.el-input {
  width: 240px;
}
strong {
  font-size: 16px;
  color: #182942;
}
.reason {
  color: #b53333;
  font-size: 13px;
  overflow-wrap: anywhere;
}
dl {
  margin: 0;
  display: flex;
  gap: 20px 40px;
  padding: 4px 60px;
  flex-wrap: wrap;
}
dd {
  margin: 4px 0 0;
}
@media (max-width: 840px) {
  .toolbar,
  .filters,
  .identity {
    flex-wrap: wrap;
  }
  .summary,
  .filters {
    padding: 14px;
  }
  .el-input {
    width: 100%;
  }
  .hint {
    display: none;
  }
}
</style>
