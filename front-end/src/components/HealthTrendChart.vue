<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { use, type ComposeOption } from 'echarts/core'
import { LineChart, type LineSeriesOption } from 'echarts/charts'
import {
  GridComponent,
  TooltipComponent,
  type GridComponentOption,
  type TooltipComponentOption,
} from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import { useCanvasChart } from '@/composables/useCanvasChart'
import { getChartColors } from '@/lib/chartTheme'
import type { BodyComposition } from '@/api/health'

use([LineChart, GridComponent, TooltipComponent, CanvasRenderer])

type MetricField = 'bodyWeight' | 'bodyFatPercentage' | 'leanBodyMass'
type ChartOption = ComposeOption<LineSeriesOption | GridComponentOption | TooltipComponentOption>
const props = withDefaults(
  defineProps<{
    records: BodyComposition[]
    field?: MetricField
    color?: string
    compact?: boolean
    unit?: string
  }>(),
  { field: 'bodyWeight', compact: false, unit: 'kg' },
)

const chartElement = ref<HTMLDivElement | null>(null)

const metricNames: Record<MetricField, string> = {
  bodyWeight: '体重',
  bodyFatPercentage: '体脂率',
  leanBodyMass: '去脂体重',
}
const orderedRecords = computed(() =>
  [...props.records].sort((a, b) => a.date.localeCompare(b.date)),
)
const validRecords = computed(() =>
  orderedRecords.value.filter((record) => {
    const value = record[props.field]
    return value !== null && Number.isFinite(value)
  }),
)
// Use actual recorded dates as categories: unrecorded days must not consume chart width.
// Keep null metric entries in this timeline so a missing metric still breaks the line.
const recordIntervals = computed(() =>
  orderedRecords.value.map((record, index, records) => {
    const previous = records[index - 1]
    if (!previous) return 0
    const days = Math.round((timestamp(record.date) - timestamp(previous.date)) / 86_400_000)
    return Number.isFinite(days) ? Math.max(0, days) : 0
  }),
)
const foldedDays = computed(() =>
  recordIntervals.value.reduce((total, days) => total + Math.max(0, days - 1), 0),
)
const crossesYear = computed(
  () => orderedRecords.value[0]?.date.slice(0, 4) !== orderedRecords.value.at(-1)?.date.slice(0, 4),
)
const spacingDescription = computed(() =>
  foldedDays.value > 0
    ? `已折叠 ${foldedDays.value} 个无记录日 · 测量记录等距排列`
    : '测量记录等距排列 · 悬停查看实际日期',
)
const accessibleDescription = computed(() => {
  const first = validRecords.value[0]
  const last = validRecords.value.at(-1)
  if (!first || !last) return `暂无${metricNames[props.field]}数据`
  return `${metricNames[props.field]}趋势图，${first.date} 至 ${last.date}，共 ${validRecords.value.length} 次测量。首次数值 ${first[props.field]} ${props.unit}，最近数值 ${last[props.field]} ${props.unit}。横轴按记录等距排列，不表示实际时间间隔；已折叠 ${foldedDays.value} 个无记录日。缺失指标不连接。`
})
const shortDate = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  month: 'numeric',
  day: 'numeric',
})
const dateWithYear = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  year: 'numeric',
  month: 'numeric',
  day: 'numeric',
})

function timestamp(date: string) {
  return Date.parse(`${date.slice(0, 10)}T00:00:00+08:00`)
}

function makeOption(element: HTMLDivElement, animate: boolean): ChartOption {
  const hostStyle = getComputedStyle(element)
  const { ink, muted, line, surface } = getChartColors(hostStyle)
  const metricVariables: Record<MetricField, string> = {
    bodyWeight: '--metric-weight',
    bodyFatPercentage: '--metric-fat',
    leanBodyMass: '--metric-lean',
  }
  // Resolve the inherited theme token before handing its actual color to canvas.
  const color =
    props.color || hostStyle.getPropertyValue(metricVariables[props.field]).trim() || '#b923d1'
  const values = validRecords.value.map((record) => record[props.field] as number)
  const minimum = values.length ? Math.min(...values) : 0
  const maximum = values.length ? Math.max(...values) : 1
  const padding = Math.max((maximum - minimum) * 0.22, props.field === 'bodyWeight' ? 0.6 : 0.4)
  const data = orderedRecords.value.map((record) => {
    const value = record[props.field]
    return value !== null && Number.isFinite(value) ? value : null
  })

  return {
    animation: animate,
    animationDuration: 450,
    animationDurationUpdate: 250,
    textStyle: { fontFamily: '-apple-system, BlinkMacSystemFont, "SF Pro Text", sans-serif' },
    grid: { top: 20, bottom: 30, left: props.compact ? 40 : 48, right: 15 },
    tooltip: {
      trigger: 'axis',
      confine: true,
      renderMode: 'richText',
      backgroundColor: surface,
      borderColor: line,
      padding: [12, 15],
      textStyle: { color: ink, fontSize: 12, lineHeight: 22 },
      axisPointer: {
        type: 'line',
        lineStyle: { color, type: 'dashed', opacity: 0.5 },
      },
      formatter(params) {
        const point = Array.isArray(params) ? params[0] : params
        const record = point ? orderedRecords.value[point.dataIndex] : undefined
        if (!record) return ''
        const value = record[props.field]
        const interval = recordIntervals.value[point!.dataIndex] ?? 0
        const gap =
          interval > 1
            ? `\n与上条记录间隔 ${interval} 天\n无记录日期已折叠（${interval - 1} 天）`
            : ''
        const formattedValue =
          value === null || !Number.isFinite(value)
            ? '未记录'
            : `${new Intl.NumberFormat('zh-CN', { maximumFractionDigits: 2 }).format(value)} ${props.unit}`
        return `${record.date}\n${metricNames[props.field]}  ${formattedValue}${gap}`
      },
    },
    xAxis: {
      type: 'category',
      data: orderedRecords.value.map((record) => record.date),
      boundaryGap: data.length === 1,
      axisLine: { show: false },
      axisTick: { show: false },
      splitLine: { show: false },
      axisLabel: {
        color: muted,
        fontSize: 11,
        margin: 14,
        hideOverlap: true,
        formatter: (value: string) => {
          const date = timestamp(value)
          return Number.isFinite(date)
            ? (crossesYear.value ? dateWithYear : shortDate).format(date)
            : value
        },
      },
      axisPointer: { label: { show: false } },
    },
    yAxis: {
      type: 'value',
      min: Math.max(0, Math.floor((minimum - padding) * 10) / 10),
      max: Math.ceil((maximum + padding) * 10) / 10,
      splitNumber: 3,
      axisLine: { show: false },
      axisTick: { show: false },
      axisLabel: { color: muted, fontSize: 11, margin: 12 },
      splitLine: { lineStyle: { color: line, type: 'dashed' } },
    },
    series: [
      {
        name: metricNames[props.field],
        type: 'line',
        data,
        smooth: false,
        connectNulls: false,
        showSymbol: validRecords.value.length === 1 || data.length <= 14,
        symbol: 'circle',
        symbolSize: data.length === 1 ? 9 : 6,
        itemStyle: { color, borderWidth: 2, borderColor: surface },
        lineStyle: { color, width: 2.5, cap: 'round', join: 'round' },
        areaStyle: {
          color: {
            type: 'linear',
            x: 0,
            y: 0,
            x2: 0,
            y2: 1,
            colorStops: [
              { offset: 0, color },
              { offset: 1, color: 'transparent' },
            ],
          },
          opacity: 0.12,
        },
        emphasis: { itemStyle: { borderWidth: 3, shadowBlur: 8, shadowColor: color } },
      },
    ],
  }
}

const { renderChart } = useCanvasChart(chartElement, makeOption, { observeBody: true })
watch(() => [props.records, props.field, props.color, props.compact, props.unit], renderChart, {
  deep: true,
})
</script>

<template>
  <div class="health-trend-figure">
    <div
      ref="chartElement"
      class="health-trend-chart"
      :class="{ 'is-compact': compact }"
      role="img"
      :aria-label="accessibleDescription"
    />
    <p v-if="orderedRecords.length > 1" class="chart-spacing-note">
      <span v-if="foldedDays > 0" class="fold-mark" aria-hidden="true">//</span>
      {{ spacingDescription }}
    </p>
  </div>
</template>

<style scoped src="./HealthTrendChart.css"></style>
