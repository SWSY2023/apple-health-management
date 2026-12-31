<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { use, type ComposeOption } from 'echarts/core'
import { BarChart, LineChart, type BarSeriesOption, type LineSeriesOption } from 'echarts/charts'
import {
  DataZoomComponent,
  GridComponent,
  LegendComponent,
  MarkLineComponent,
  TooltipComponent,
  type DataZoomComponentOption,
  type GridComponentOption,
  type LegendComponentOption,
  type TooltipComponentOption,
} from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import { useCanvasChart } from '@/composables/useCanvasChart'
import { getChartColors } from '@/lib/chartTheme'

use([
  BarChart,
  LineChart,
  GridComponent,
  TooltipComponent,
  LegendComponent,
  MarkLineComponent,
  DataZoomComponent,
  CanvasRenderer,
])

export type ChartOption = ComposeOption<
  | BarSeriesOption
  | LineSeriesOption
  | GridComponentOption
  | TooltipComponentOption
  | LegendComponentOption
  | DataZoomComponentOption
>

defineOptions({ inheritAttrs: false })

const props = withDefaults(
  defineProps<{
    option: ChartOption | null
    height?: string
    compact?: boolean
    ariaLabel?: string
    legendAxisUnits?: readonly [string, string]
  }>(),
  { height: '', compact: false, ariaLabel: '数据图表' },
)

const chartElement = ref<HTMLDivElement | null>(null)
const seriesSelection = ref<Record<string, boolean>>({})
const legendItems = computed(() => {
  const units = props.legendAxisUnits
  const series = props.option?.series
  if (!units || !Array.isArray(series)) return []

  return series.flatMap((item) => {
    const lineStyle = item.type === 'line' ? item.lineStyle : undefined
    const color = lineStyle?.color ?? item.itemStyle?.color
    if (typeof item.name !== 'string' || typeof color !== 'string') return []
    const onRight = item.yAxisIndex === 1
    return [
      {
        name: item.name,
        axis: onRight ? '右轴' : '左轴',
        unit: onRight ? units[1] : units[0],
        kind: item.type === 'bar' ? 'bar' : (lineStyle?.type ?? 'solid'),
        color,
        opacity: item.itemStyle?.opacity,
      },
    ]
  })
})

function toggleSeries(name: string) {
  const visible = seriesSelection.value[name] === false
  seriesSelection.value[name] = visible
  chart.value?.dispatchAction({ type: visible ? 'legendSelect' : 'legendUnSelect', name })
}

function makeOption(element: HTMLDivElement, animate: boolean): ChartOption | null {
  if (!props.option) return null
  const colors = getChartColors(getComputedStyle(element))
  return {
    animation: animate,
    animationDuration: 420,
    animationDurationUpdate: 240,
    textStyle: {
      fontFamily: '-apple-system, BlinkMacSystemFont, "SF Pro Text", sans-serif',
    },
    ...props.option,
    ...(legendItems.value.length && {
      legend: { show: false, selected: { ...seriesSelection.value } },
    }),
    tooltip: {
      confine: true,
      renderMode: 'html',
      backgroundColor: colors.surface,
      borderColor: colors.line,
      padding: [10, 14],
      textStyle: { color: colors.ink, fontSize: 12, lineHeight: 20 },
      extraCssText: 'border-radius:14px;box-shadow:0 8px 30px -12px rgba(0,0,0,.25);',
      ...(props.option.tooltip as object),
    },
  }
}

const { chart, renderChart } = useCanvasChart(chartElement, makeOption)
watch(() => props.option, renderChart, { deep: true })
</script>

<template>
  <ul v-if="legendItems.length" class="chart-legend" aria-label="图例">
    <li v-for="item in legendItems" :key="item.name">
      <button
        type="button"
        class="chart-legend-button"
        :aria-pressed="seriesSelection[item.name] !== false"
        @click="toggleSeries(item.name)"
      >
        <span
          class="chart-legend-swatch"
          :data-kind="item.kind"
          :style="{ color: item.color, opacity: item.opacity }"
          aria-hidden="true"
        />
        <span>{{ item.name }}</span>
        <span class="chart-legend-axis">{{ item.axis }} · {{ item.unit }}</span>
      </button>
    </li>
  </ul>
  <div
    v-bind="$attrs"
    ref="chartElement"
    class="glass-chart"
    :class="{ 'is-compact': compact }"
    :style="height ? { height } : undefined"
    role="img"
    :aria-label="ariaLabel"
  />
</template>

<style scoped src="./GlassChart.css"></style>
