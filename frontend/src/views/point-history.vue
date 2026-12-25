<template>
  <section>
    <router-link class="back" :to="{ name: 'DeviceDetail', params: { id: route.params.id } }">
      <el-icon><ArrowLeft /></el-icon>
      设备详情
    </router-link>
    <div class="heading">
      <h1>历史曲线</h1>
      <span v-if="device">{{ device.deviceName }} · {{ device.deviceCode }}</span>
    </div>
    <div v-if="configError" class="panel message" role="alert">
      <p>{{ configError }}</p>
      <el-button :icon="Refresh" @click="loadConfig">重新加载</el-button>
    </div>
    <el-skeleton v-else-if="!device" :rows="5" animated />
    <el-empty v-else-if="!points.length" class="panel" description="暂无点位配置" />
    <template v-else>
      <div class="panel controls">
        <div class="field">
          <span>点位</span>
          <el-select
            :model-value="point?.id"
            aria-label="选择点位"
            placeholder="选择点位"
            filterable
            @change="selectPoint"
          >
            <el-option v-for="p in points" :key="p.id" :label="p.pointName + ' · ' + p.pointCode" :value="p.id" />
          </el-select>
        </div>
        <div class="field">
          <span>时间范围 (UTC)</span>
          <div class="dates">
            <input v-model="range[0]" aria-label="开始时间 UTC" type="datetime-local" step="1" @input="editRange" />
            <span>至</span>
            <input v-model="range[1]" aria-label="结束时间 UTC" type="datetime-local" step="1" @input="editRange" />
          </div>
        </div>
        <el-button type="primary" :disabled="!point" :loading="loading" :icon="Search" @click="query()">查询</el-button>
        <div class="presets">
          <span>最近</span>
          <button
            v-for="item in presets"
            :key="item.minutes"
            :aria-pressed="preset === item.minutes"
            @click="chooseRange(item.minutes)"
          >
            {{ item.label }}
          </button>
        </div>
      </div>
      <el-alert v-if="!point" title="该点位不在当前设备中，请重新选择" type="warning" :closable="false" show-icon />
      <div v-else class="panel results">
        <div class="heading">
          <h2>{{ point.pointName }}{{ point.unit ? ' (' + point.unit + ')' : '' }}</h2>
          <span>{{ point.pointCode }}</span>
        </div>
        <el-alert v-if="failure" :title="failure" type="error" :closable="false" show-icon />
        <el-skeleton v-else-if="loading" :rows="6" animated />
        <el-empty v-else-if="!result" description="点击查询以查看所选时间范围" />
        <el-empty v-else-if="!result.total" description="该时间范围内暂无历史样本" />
        <template v-else-if="series">
          <div class="legend">
            <span class="good">有效 {{ result.records.length - series.failures.length }}</span>
            <span class="bad">采集失败 {{ series.failures.length }}</span>
            <span v-if="intervalMs" class="gap">疑似缺口 {{ series.gaps.length }} 段</span>
            <span>
              UTC · {{ formatUtc(result.records[0].collectedAt) }} 至
              {{ formatUtc(result.records[result.records.length - 1].collectedAt) }}
            </span>
          </div>
          <history-chart :key="chartKey" :point="point" :series="series" :periodic="!!intervalMs" />
          <p v-if="intervalMs" class="hint">
            按当前任务周期 {{ intervalMs }} ms 估算，超过 {{ intervalMs * 1.5 }} ms
            的空档以浅黄色标出。拖动下方滑块可缩放。
          </p>
          <p v-else class="hint">
            {{ point.collectTaskId == null ? '仅手动试读' : '未获取到采集周期' }}，只显示样本，不推断缺口。
          </p>
          <div v-if="result.total > segmentSize" class="pager">
            <span>共 {{ result.total }} 条，每段最多 {{ segmentSize }} 条，首段为最新数据</span>
            <el-pagination
              :total="result.total"
              :page-size="segmentSize"
              :current-page="result.segment"
              layout="prev, pager, next"
              :pager-count="5"
              @current-change="query($event, result)"
            />
          </div>
          <details v-if="series.failures.length">
            <summary>查看失败记录（{{ series.failures.length }}）</summary>
            <div class="failures">
              <p v-for="row in series.failures" :key="row.sampleId">
                <time>{{ formatUtc(row.collectedAt) }} UTC</time>
                {{ row.failureType }} {{ row.failureReason }}
              </p>
            </div>
          </details>
        </template>
      </div>
    </template>
  </section>
</template>

<script setup lang="ts">
import { computed, defineAsyncComponent, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ArrowLeft, Refresh, Search } from '@element-plus/icons-vue'
import { getDevice, type IotDeviceVO } from '@/api/device'
import { getDevicePoints, type IotPointVO } from '@/api/point'
import { getCollectTasks, type IotCollectTaskVO } from '@/api/collect-task'
import { errorMessage } from '@/utils/request'
import { formatUtc } from '@/utils/time'
import { buildSeries, loadSegment, recentRange, segmentSize, utcRange, type HistorySegment } from '@/utils/history'
import { isAxiosError } from 'axios'

const HistoryChart = defineAsyncComponent(() => import('@/components/history-chart.vue'))
const route = useRoute()
const router = useRouter()
const id = Number(route.params.id)
const device = shallowRef<IotDeviceVO>()
const points = shallowRef<IotPointVO[]>([])
const tasks = shallowRef<IotCollectTaskVO[]>([])
const point = computed(() =>
  route.query.point == null ? points.value[0] : points.value.find((p) => String(p.id) === route.query.point)
)
const intervalMs = computed(
  () => tasks.value.find((t) => t.deviceId === id && t.id === point.value?.collectTaskId)?.intervalMs
)
const presets = [
  { minutes: 15, label: '15 分钟' },
  { minutes: 60, label: '1 小时' },
  { minutes: 360, label: '6 小时' },
  { minutes: 1440, label: '24 小时' },
]
const preset = ref(60)
const range = ref(recentRange(preset.value))
const configError = ref('')
const loading = ref(false)
const failure = ref('')
const result = shallowRef<HistorySegment>()
const chartKey = ref(0)
const series = computed(() => result.value && buildSeries(result.value, intervalMs.value))
let active: AbortController | undefined
let disposed = false

async function loadConfig() {
  configError.value = ''
  if (!Number.isSafeInteger(id)) {
    configError.value = '设备 ID 超出可用范围'
    return
  }
  try {
    const [info, config, periods] = await Promise.all([
      getDevice(id),
      getDevicePoints(id),
      getCollectTasks().catch(() => []),
    ])
    if (info.id !== id || !Array.isArray(config)) throw new Error()
    device.value = info
    tasks.value = Array.isArray(periods) ? periods : []
    points.value = config
  } catch (cause) {
    configError.value = '无法加载点位配置，' + errorMessage(cause)
  }
}

function selectPoint(pointId: number) {
  router.replace({ query: { point: pointId } })
}

function reset() {
  active?.abort()
  loading.value = false
  failure.value = ''
  result.value = undefined
}

function editRange() {
  preset.value = 0
  reset()
}

function chooseRange(minutes: number) {
  preset.value = minutes
  query()
}

async function query(segment = 1, previous?: HistorySegment) {
  // 分段时沿用首次查询的精确边界，避免每次翻页都向前移动。
  reset()
  if (!point.value || disposed) return
  const request = new AbortController()
  active = request
  loading.value = true
  try {
    if (!previous && preset.value) range.value = recentRange(preset.value)
    const bounds = previous?.range ?? utcRange(...range.value)
    const data = await loadSegment(point.value.id, bounds, segment, request.signal, previous?.total)
    if (!request.signal.aborted) {
      chartKey.value++
      result.value = data
    }
  } catch (cause) {
    if (!request.signal.aborted) {
      failure.value = isAxiosError(cause) || !(cause instanceof Error) ? errorMessage(cause) : cause.message
    }
  } finally {
    if (!request.signal.aborted) loading.value = false
  }
}

watch(point, () => query())
onMounted(loadConfig)
onBeforeUnmount(() => {
  disposed = true
  active?.abort()
})
</script>

<style scoped>
section {
  max-width: 1540px;
  margin: auto;
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 18px;
}
.back,
.heading,
.controls,
.dates,
.presets,
.legend,
.pager {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
}
.back {
  width: fit-content;
  color: var(--el-color-primary);
  gap: 5px;
}
.heading span,
.hint,
.legend,
.pager,
.presets {
  color: var(--muted);
  font-size: 13px;
}
h1 {
  font-size: 24px;
}
h2 {
  font-size: 18px;
}
.panel {
  background: white;
  border-radius: 12px;
  border: 1px solid var(--line);
  padding: 22px;
  min-width: 0;
}
.controls {
  align-items: flex-end;
  gap: 14px 20px;
}
.field {
  display: grid;
  gap: 8px;
  max-width: 100%;
}
.el-select {
  width: min(246px, 100%);
}
.dates {
  gap: 8px;
}
input {
  font: inherit;
  color: #334866;
  border: 1px solid #d5dde9;
  height: 32px;
  border-radius: 5px;
  padding: 0 8px;
  max-width: 100%;
}
.presets {
  width: 100%;
  gap: 8px;
}
.presets button {
  cursor: pointer;
  background: #f4f7fb;
  color: #50637d;
  border-radius: 5px;
  padding: 5px 10px;
  border: 0;
}
.presets button[aria-pressed='true'],
.presets button:hover {
  color: #2059d1;
  background: #eaf2ff;
}
.results .heading {
  margin-bottom: 16px;
}
.legend {
  gap: 8px 18px;
}
.legend span:last-child {
  margin-left: auto;
}
.good::before,
.bad::before,
.gap::before {
  content: '';
  display: inline-block;
  margin-right: 7px;
  height: 9px;
  width: 9px;
  border-radius: 50%;
  background: #2463eb;
}
.bad::before {
  background: #d73a40;
  border-radius: 1px;
  transform: rotate(45deg);
}
.gap::before {
  background: #ffd47d;
  border-radius: 1px;
}
.pager,
details {
  border-top: 1px solid var(--line);
  margin-top: 16px;
  padding-top: 14px;
  justify-content: space-between;
}
summary {
  cursor: pointer;
  color: #b53333;
}
.failures {
  overflow: auto;
  max-height: 220px;
  margin-top: 12px;
  line-height: 1.9;
  overflow-wrap: anywhere;
}
time {
  color: var(--muted);
  margin-right: 12px;
}
.message .el-button {
  margin-top: 12px;
}
@media (max-width: 840px) {
  .panel {
    padding: 14px;
  }
  .dates {
    display: grid;
  }
  .field,
  .el-select {
    width: 100%;
  }
  .legend span:last-child {
    margin-left: 0;
  }
}
</style>
