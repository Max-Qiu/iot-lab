<template>
  <div ref="container" class="chart" role="img" :aria-label="point.pointName + '历史曲线，时间为 UTC'"></div>
</template>

<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { init, use, type ECharts } from 'echarts/core'
import { LineChart, ScatterChart } from 'echarts/charts'
import { DataZoomComponent, GridComponent, MarkAreaComponent, TooltipComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import type { IotPointVO } from '@/api/point'
import type { buildSeries } from '@/utils/history'
import { formatUtc } from '@/utils/time'

use([LineChart, ScatterChart, DataZoomComponent, GridComponent, MarkAreaComponent, TooltipComponent, CanvasRenderer])

// 每次查询由父组件挂载一张新图，缩放窗口不会沿用上个点位的范围。
const props = defineProps<{
  point: IotPointVO
  series: ReturnType<typeof buildSeries>
  periodic: boolean
}>()
const container = ref<HTMLDivElement>()
let chart: ECharts | undefined
let observer: ResizeObserver | undefined

onMounted(() => {
  const { point, series, periodic } = props
  const isBool = point.dataType === 'BOOL'
  const unit = point.unit ? ' ' + point.unit : ''
  const { values, start, end, gaps, failures } = series
  chart = init(container.value!)
  chart.setOption({
    useUTC: true,
    animation: false,
    grid: { top: 42, right: 26, bottom: 80, left: 20, containLabel: true },
    tooltip: {
      trigger: 'axis',
      confine: true,
      renderMode: 'richText',
      formatter: (params) => {
        const lines: string[] = []
        for (const item of Array.isArray(params) ? params : [params]) {
          if (!Array.isArray(item.value)) continue
          const [time, value] = item.value
          if (!lines.length) lines.push(formatUtc(new Date(time).toISOString()) + ' UTC')
          if (item.seriesIndex === 1) {
            const failure = failures[item.dataIndex]
            lines.push(['采集失败', failure.failureType, failure.failureReason].filter(Boolean).join(' · '))
          } else if (value != null) {
            lines.push(point.pointName + '  ' + (isBool ? String(Boolean(value)) : value + unit))
          }
        }
        return lines.length > 1 ? lines.join('\n') : ''
      },
    },
    xAxis: {
      type: 'time',
      min: start,
      max: Math.max(end, start + 1),
      axisLabel: {
        hideOverlap: true,
        color: '#63748e',
        formatter: (time: number) =>
          new Date(time)
            .toISOString()
            .slice(end - start >= 86400000 ? 5 : 11, end - start >= 86400000 ? 16 : 19)
            .replace('T', ' '),
      },
      axisLine: { lineStyle: { color: '#cfd9e7' } },
      splitNumber: 6,
    },
    yAxis: [
      {
        type: 'value',
        scale: true,
        name: point.unit || '',
        nameLocation: 'end',
        splitLine: { lineStyle: { color: '#e8eef6', type: 'dashed' } },
        axisLabel: { color: '#63748e' },
        ...(isBool
          ? { min: 0, max: 1, interval: 1, axisLabel: { formatter: (value: number) => String(Boolean(value)) } }
          : {}),
        show: values.some(([, value]) => value != null),
      },
      // 失败标记单独定位在图底，避免伪造数值或改变主轴范围。
      { type: 'value', show: false, min: 0, max: 1 },
    ],
    dataZoom: [
      { type: 'inside', filterMode: 'none', zoomOnMouseWheel: 'ctrl' },
      { type: 'slider', filterMode: 'none', bottom: 12, height: 24, showDetail: false, showDataShadow: false },
    ],
    series: [
      {
        type: 'line',
        name: point.pointName,
        data: values,
        connectNulls: false,
        step: isBool ? 'end' : false,
        symbol: 'circle',
        showSymbol: true,
        symbolSize: periodic && values.length > 120 ? 3 : 7,
        lineStyle: { width: 2, opacity: periodic ? 1 : 0 },
        itemStyle: { color: '#2463eb' },
        markArea: {
          silent: true,
          itemStyle: { color: 'rgba(244, 174, 42, .17)' },
          data: gaps.map(([from, to]) => [{ xAxis: from }, { xAxis: to }]),
        },
      },
      {
        type: 'scatter',
        name: '采集失败',
        yAxisIndex: 1,
        symbol: 'diamond',
        symbolSize: 11,
        itemStyle: { color: '#d73a40', opacity: 1 },
        data: failures.map((row) => [Date.parse(row.collectedAt), 0.035]),
      },
    ],
  })
  observer = new ResizeObserver(() => chart?.resize())
  observer.observe(container.value!)
})
onBeforeUnmount(() => {
  observer?.disconnect()
  chart?.dispose()
})
</script>

<style scoped>
.chart {
  height: clamp(300px, 43vh, 540px);
  width: 100%;
}
</style>
