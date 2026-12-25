<template>
  <section>
    <div class="heading">
      <div>
        <h1>告警事件</h1>
        <p>按触发时间倒序排列 · 时间均为 UTC</p>
      </div>
      <el-button type="primary" :icon="Refresh" :loading="loading" @click="load(page)">刷新</el-button>
    </div>
    <div class="panel">
      <div class="filters">
        <div class="tabs" role="group" aria-label="告警状态">
          <button v-for="tab in tabs" :key="tab.label" :aria-pressed="status === tab.value" @click="status = tab.value">
            {{ tab.label }}
          </button>
        </div>
        <router-link v-if="route.query.deviceId !== undefined" to="/alarms" class="scope" aria-label="清除设备筛选">
          设备 #{{ route.query.deviceId }}
          <el-icon><Close /></el-icon>
        </router-link>
        <select v-model="confirmation" aria-label="确认状态">
          <option value="">全部确认状态</option>
          <option value="pending">未确认</option>
          <option value="done">已确认</option>
        </select>
      </div>
      <el-alert v-if="notice" :type="notice.type" :title="notice.text" show-icon @close="notice = null" />
      <div v-if="failure" class="message" role="alert">
        <p>{{ failure }}</p>
        <el-button :icon="Refresh" @click="load(page)">重新加载</el-button>
      </div>
      <el-skeleton v-else-if="loading" :rows="5" class="message" animated />
      <el-empty v-else-if="!rows.length" description="暂无符合条件的告警事件" :image-size="96" />
      <template v-else>
        <table>
          <thead>
            <tr>
              <th>规则 / 级别</th>
              <th>设备 / 点位</th>
              <th>告警状态</th>
              <th>触发值 / 时间</th>
              <th>恢复值 / 时间</th>
              <th>人工确认</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in rows" :key="row.id">
              <td data-label="规则">
                <strong>{{ ruleName(row) }}</strong>
                <small>{{ row.severity }} · #{{ row.id }}</small>
              </td>
              <td data-label="设备 / 点位">
                <router-link v-if="row.deviceName" :to="'/devices/' + row.deviceId">{{ row.deviceName }}</router-link>
                <span v-else>设备 #{{ row.deviceId }}</span>
                <small>{{ row.pointName || '点位 #' + row.pointId }}</small>
              </td>
              <td data-label="告警状态">
                <span class="state" :class="{ active: row.status === 'ACTIVE' }">
                  {{ row.status === 'ACTIVE' ? '活动中' : '已恢复' }}
                </span>
              </td>
              <td data-label="触发">
                {{ row.triggerValue }} {{ row.unit }}
                <small>{{ formatUtc(row.triggeredAt) }}</small>
              </td>
              <td data-label="恢复">
                <template v-if="row.recoveredAt">
                  {{ row.recoveredValue }} {{ row.unit }}
                  <small>{{ formatUtc(row.recoveredAt) }}</small>
                </template>
                <span v-else class="muted">—</span>
              </td>
              <td data-label="人工确认">
                <template v-if="row.acknowledgedAt">
                  已确认 · {{ row.acknowledgedBy }}
                  <small>{{ formatUtc(row.acknowledgedAt) }}</small>
                </template>
                <div v-else class="pending">
                  未确认
                  <el-button
                    type="primary"
                    plain
                    size="small"
                    :disabled="!Number.isSafeInteger(row.id)"
                    @click="open(row)"
                  >
                    确认
                  </el-button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
        <div class="pager">
          <span>共 {{ total }} 条</span>
          <el-pagination
            :total="total"
            :page-size="size"
            :current-page="page"
            layout="prev, pager, next"
            :pager-count="5"
            @current-change="load"
          />
        </div>
      </template>
    </div>
    <el-dialog
      v-model="visible"
      title="确认告警"
      width="min(420px, 92vw)"
      :close-on-click-modal="false"
      :close-on-press-escape="!saving"
      :show-close="!saving"
      destroy-on-close
    >
      <form v-if="selected" @submit.prevent="submit">
        <strong>{{ ruleName(selected) }} · #{{ selected.id }}</strong>
        <p>{{ selected.deviceName || '设备 #' + selected.deviceId }} · {{ formatUtc(selected.triggeredAt) }} UTC</p>
        <p>确认只记录已知悉，不改变告警状态。提交后无法修改确认人。</p>
        <label for="actor">确认人</label>
        <el-input id="actor" v-model="actor" maxlength="100" :disabled="saving" placeholder="手工填写值班员姓名" />
        <p v-if="saveError" role="alert" class="error">{{ saveError }}</p>
        <div class="actions">
          <el-button :disabled="saving" @click="visible = false">取消</el-button>
          <el-button native-type="submit" type="primary" :disabled="!actor.trim()" :loading="saving">
            提交确认
          </el-button>
        </div>
      </form>
    </el-dialog>
  </section>
</template>

<script setup lang="ts">
import { onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { useRoute } from 'vue-router'
import { Close, Refresh } from '@element-plus/icons-vue'
import { isAxiosError } from 'axios'
import { acknowledgeAlarm, getAlarms, type AlarmStatus, type AlarmVO } from '@/api/alarm'
import { errorMessage } from '@/utils/request'
import { formatUtc } from '@/utils/time'

const route = useRoute()
const size = 20
const tabs = [
  { label: '全部事件', value: undefined },
  { label: '活动中', value: 'ACTIVE' },
  { label: '已恢复', value: 'RECOVERED' },
] as const
const status = ref<AlarmStatus>()
const confirmation = ref('')
const rows = shallowRef<AlarmVO[]>([])
const total = ref(0)
const page = ref(1)
const loading = ref(false)
const failure = ref('')
const notice = ref<{ type: 'success' | 'warning'; text: string } | null>(null)
const selected = shallowRef<AlarmVO>()
const visible = ref(false)
const actor = ref('')
const saving = ref(false)
const saveError = ref('')
let pending: AbortController | undefined
let disposed = false

function ruleName(row: AlarmVO) {
  return row.ruleName || '规则 #' + row.ruleId
}

async function load(target: number) {
  pending?.abort()
  const current = new AbortController()
  pending = current
  loading.value = true
  failure.value = ''
  page.value = target
  try {
    const id = route.query.deviceId
    if (id !== undefined && (typeof id !== 'string' || !/^[1-9]\d*$/.test(id) || !Number.isSafeInteger(Number(id)))) {
      failure.value = '设备 ID 无效，请清除设备筛选'
      return
    }
    const result = await getAlarms(
      {
        status: status.value,
        acknowledged: confirmation.value ? confirmation.value === 'done' : undefined,
        deviceId: id ? Number(id) : undefined,
        page: target,
        size,
      },
      current.signal
    )
    if (current.signal.aborted) return
    // 确认后可能移出“未确认”列表。末页变空时退回仍有数据的最后一页。
    const last = Math.max(1, Math.ceil(result.total / size))
    if (target > last) return load(last)
    rows.value = result.records
    total.value = result.total
  } catch (error) {
    if (!current.signal.aborted) failure.value = errorMessage(error)
  } finally {
    if (!current.signal.aborted) loading.value = false
  }
}

function open(row: AlarmVO) {
  notice.value = null
  selected.value = row
  actor.value = ''
  saveError.value = ''
  visible.value = true
}

async function submit() {
  const row = selected.value
  if (saving.value || !row || !actor.value.trim()) return
  saving.value = true
  saveError.value = ''
  try {
    await acknowledgeAlarm(row.id, actor.value.trim())
    notice.value = { type: 'success', text: '已确认告警 #' + row.id }
  } catch (error) {
    if (!isAxiosError(error) || ![404, 409].includes(error.response?.status ?? 0)) {
      saveError.value = errorMessage(error)
      return
    }
    notice.value = { type: 'warning', text: errorMessage(error) }
  } finally {
    saving.value = false
  }
  visible.value = false
  if (!disposed) await load(page.value)
}

watch(
  [status, confirmation, () => route.query.deviceId],
  () => {
    notice.value = null
    void load(1)
  },
  { immediate: true }
)
onBeforeUnmount(() => {
  disposed = true
  pending?.abort()
})
</script>

<style scoped>
section {
  max-width: 1540px;
  margin: auto;
}
.heading,
.filters,
.pager,
.actions,
.pending,
.tabs,
.scope {
  display: flex;
  align-items: center;
  gap: 12px;
}
.heading,
.pager {
  justify-content: space-between;
}
h1 {
  font-size: 24px;
  font-weight: 650;
}
p,
small,
.pager,
.muted {
  color: var(--muted);
}
p {
  margin-top: 5px;
  font-size: 13px;
}
.panel {
  background: white;
  border-radius: 12px;
  border: 1px solid var(--line);
  overflow: hidden;
  margin-top: 22px;
  container-type: inline-size;
}
.filters {
  padding: 16px 20px;
  flex-wrap: wrap;
}
.tabs {
  gap: 3px;
  padding: 3px;
  background: #f1f5fb;
  border-radius: 8px;
}
.tabs button {
  border: 0;
  background: transparent;
  color: #526782;
  padding: 7px 15px;
  cursor: pointer;
  border-radius: 6px;
  font-size: 14px;
}
.tabs [aria-pressed='true'] {
  color: var(--el-color-primary);
  background: white;
  box-shadow: 0 1px 4px #1629451a;
  font-weight: 600;
}
.scope {
  gap: 6px;
  font-size: 13px;
  background: #eef4ff;
  padding: 5px 9px;
  border-radius: 5px;
}
select {
  margin-left: auto;
  background: white;
  color: #334861;
  border-radius: 6px;
  border: 1px solid #d9e1ed;
  padding: 7px 12px;
  font: inherit;
}
table {
  width: 100%;
  table-layout: fixed;
  border-collapse: collapse;
  text-align: left;
}
th,
td {
  padding: 15px 12px;
  overflow-wrap: anywhere;
}
th {
  background: #f7f9fc;
  color: #526782;
  font-weight: 500;
  font-size: 13px;
}
th:first-child,
td:first-child {
  padding-left: 20px;
}
th:nth-child(3) {
  width: 108px;
}
td {
  border-bottom: 1px solid #edf1f6;
}
strong {
  font-weight: 600;
}
small {
  display: block;
  font-size: 12px;
  margin-top: 4px;
}
a {
  color: var(--el-color-primary);
}
a:hover {
  text-decoration: underline;
}
.state {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  background: #e8f8f1;
  color: #087553;
  border-radius: 15px;
  padding: 4px 10px;
  font-size: 13px;
}
.state::before {
  content: '';
  width: 6px;
  height: 6px;
  background: currentColor;
  border-radius: 50%;
}
.active {
  color: #bc3434;
  background: #fff0ef;
}
.pending {
  font-size: 13px;
  color: #526782;
}
.pager {
  padding: 14px 20px;
  font-size: 13px;
  flex-wrap: wrap;
}
.message {
  text-align: center;
  padding: 46px 20px;
}
.message p {
  margin-bottom: 16px;
}
form {
  padding: 4px 6px;
}
form label {
  display: block;
  margin: 18px 0 6px;
}
.actions {
  justify-content: flex-end;
  margin-top: 22px;
  gap: 0;
}
.error {
  color: #bb3434;
}
@container (max-width: 890px) {
  .filters {
    padding: 12px;
  }
  .tabs button {
    padding-inline: 10px;
  }
  thead {
    display: none;
  }
  table,
  tbody {
    display: block;
  }
  tr {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 12px;
    padding: 16px;
    border-block-start: 1px solid var(--line);
  }
  td,
  td:first-child {
    display: block;
    padding: 0;
    border: 0;
  }
  td::before {
    content: attr(data-label);
    display: block;
    font-size: 12px;
    color: var(--muted);
    margin-bottom: 4px;
  }
  .pending {
    flex-wrap: wrap;
    gap: 6px;
  }
}
</style>
