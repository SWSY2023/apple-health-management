import { computed, type Ref } from 'vue'
import type { Analysis, DailyLedger } from '@/api/fatloss'
import type { ChartOption } from '@/components/GlassChart.vue'
import { formatFixedNumber, formatSignedNumber } from '@/lib/format'

export const balanceUnits = ['kcal', 'kcal/日'] as const
export const compositionUnits = ['kg', '%'] as const

function dateAxisZoomOptions() {
  return [
    {
      type: 'inside' as const,
      xAxisIndex: 0,
      filterMode: 'filter' as const,
      zoomOnMouseWheel: true,
      moveOnMouseMove: true,
    },
    {
      type: 'slider' as const,
      xAxisIndex: 0,
      bottom: 0,
      height: 18,
      filterMode: 'filter' as const,
      showDetail: false,
      borderColor: 'transparent',
    },
  ]
}

function formatChartValue(value: unknown, unit: string, digits = 0, signed = false) {
  if (typeof value !== 'number' || !Number.isFinite(value)) return '—'
  const amount = signed ? formatSignedNumber(value, digits) : formatFixedNumber(value, digits)
  return unit === '%' ? `${amount}%` : `${amount} ${unit}`
}

export function useFatLossCharts(ledgers: Ref<DailyLedger[]>, analysis: Ref<Analysis | null>) {
  const dates = computed(() => ledgers.value.map((ledger) => ledger.date))

  function estimateSeries(key: 'estimatedIntakeKcal' | 'balanceKcal') {
    return ledgers.value.map((ledger, index, days) => {
      const value = ledger[key]
      if (value == null || days[index - 1]?.[key] != null || days[index + 1]?.[key] != null) {
        return value
      }
      return { value, symbol: 'circle' }
    })
  }

  const balanceOption = computed<ChartOption | null>(() => {
    if (!dates.value.length) return null
    const style = getComputedStyle(document.documentElement)
    const accent = style.getPropertyValue('--accent').trim() || '#007aff'
    const coral = style.getPropertyValue('--coral').trim() || '#d82b52'
    const lean = style.getPropertyValue('--metric-lean').trim() || '#8055cf'
    const ink = style.getPropertyValue('--ink').trim() || '#1d1d1f'
    const muted = style.getPropertyValue('--muted').trim() || '#86868b'
    return {
      grid: { top: 26, bottom: 54, left: 48, right: 48 },
      dataZoom: dateAxisZoomOptions(),
      tooltip: {
        trigger: 'axis',
        valueFormatter: (value) => formatChartValue(value, balanceUnits[0]),
      },
      xAxis: {
        type: 'category',
        data: dates.value,
        axisLine: { show: false },
        axisTick: { show: false },
        axisLabel: { fontSize: 10, color: muted, hideOverlap: true },
      },
      yAxis: [
        {
          type: 'value',
          name: balanceUnits[0],
          nameGap: 8,
          nameTextStyle: { color: muted },
          axisLine: { show: false },
          axisTick: { show: false },
          splitLine: { lineStyle: { type: 'dashed' } },
          axisLabel: { fontSize: 10, color: muted },
        },
        {
          type: 'value',
          name: balanceUnits[1],
          nameGap: 8,
          nameTextStyle: { color: muted },
          axisLine: { show: false },
          axisTick: { show: false },
          splitLine: { show: false },
          axisLabel: { fontSize: 10, color: muted },
        },
      ],
      series: [
        {
          name: '基础代谢',
          type: 'bar',
          stack: 'burn',
          data: ledgers.value.map((ledger) => ledger.basalKcal),
          barMaxWidth: 16,
          itemStyle: { color: accent, opacity: 0.45, borderRadius: 0 },
        },
        {
          name: '活动消耗',
          type: 'bar',
          stack: 'burn',
          data: ledgers.value.map((ledger) => ledger.activeKcal),
          barMaxWidth: 16,
          itemStyle: { color: accent, borderRadius: [5, 5, 0, 0] },
        },
        {
          name: '28 天日均摄入（估算）',
          type: 'line',
          yAxisIndex: 1,
          data: estimateSeries('estimatedIntakeKcal'),
          symbol: 'none',
          symbolSize: 4,
          showAllSymbol: true,
          itemStyle: { color: coral },
          lineStyle: { color: coral, width: 2.5 },
          tooltip: { valueFormatter: (value) => formatChartValue(value, balanceUnits[1]) },
        },
        {
          name: '28 天日均盈亏（估算）',
          type: 'line',
          yAxisIndex: 1,
          data: estimateSeries('balanceKcal'),
          symbol: 'none',
          symbolSize: 4,
          showAllSymbol: true,
          itemStyle: { color: lean },
          lineStyle: { color: lean, width: 1.8, type: 'dashed' },
          tooltip: {
            valueFormatter: (value) => formatChartValue(value, balanceUnits[1], 0, true),
          },
          markLine: {
            silent: true,
            symbol: 'none',
            label: { show: false },
            lineStyle: { color: ink, opacity: 0.18, type: 'solid' },
            data: [{ yAxis: 0 }],
          },
        },
      ],
    }
  })

  const compositionOption = computed<ChartOption | null>(() => {
    if (!dates.value.length) return null
    const style = getComputedStyle(document.documentElement)
    const weightColor = style.getPropertyValue('--metric-weight').trim() || '#b923d1'
    const leanColor = style.getPropertyValue('--metric-lean').trim() || '#8055cf'
    const accent = style.getPropertyValue('--accent').trim() || '#007aff'
    const muted = style.getPropertyValue('--muted').trim() || '#86868b'
    return {
      grid: { top: 26, bottom: 54, left: 48, right: 48 },
      dataZoom: dateAxisZoomOptions(),
      tooltip: { trigger: 'axis' },
      xAxis: {
        type: 'category',
        data: dates.value,
        axisLine: { show: false },
        axisTick: { show: false },
        axisLabel: { fontSize: 10, color: muted, hideOverlap: true },
      },
      yAxis: [
        {
          type: 'value',
          name: compositionUnits[0],
          nameGap: 8,
          nameTextStyle: { color: muted },
          scale: true,
          axisLine: { show: false },
          axisTick: { show: false },
          splitLine: { lineStyle: { type: 'dashed' } },
          axisLabel: { fontSize: 10, color: muted },
        },
        {
          type: 'value',
          name: compositionUnits[1],
          nameGap: 8,
          nameTextStyle: { color: muted },
          scale: true,
          axisLine: { show: false },
          axisTick: { show: false },
          splitLine: { show: false },
          axisLabel: { fontSize: 10, color: muted, formatter: '{value}%' },
        },
      ],
      series: [
        {
          name: '体重',
          type: 'line',
          data: ledgers.value.map((ledger) => ledger.weightKg),
          smooth: true,
          symbol: 'none',
          connectNulls: true,
          itemStyle: { color: weightColor },
          lineStyle: { color: weightColor, width: 2.5 },
          tooltip: { valueFormatter: (value) => formatChartValue(value, compositionUnits[0], 1) },
        },
        {
          name: '去脂体重',
          type: 'line',
          data: ledgers.value.map((ledger) => ledger.leanKg),
          smooth: true,
          symbol: 'none',
          connectNulls: true,
          itemStyle: { color: leanColor },
          lineStyle: { color: leanColor, width: 2, type: 'dotted' },
          tooltip: { valueFormatter: (value) => formatChartValue(value, compositionUnits[0], 1) },
        },
        {
          name: '体脂率',
          type: 'line',
          yAxisIndex: 1,
          data: ledgers.value.map((ledger) => ledger.fatPct),
          smooth: true,
          symbol: 'none',
          connectNulls: true,
          itemStyle: { color: accent },
          lineStyle: { color: accent, width: 2, type: 'dashed' },
          tooltip: { valueFormatter: (value) => formatChartValue(value, compositionUnits[1], 1) },
        },
      ],
    }
  })

  const fuelOption = computed<ChartOption | null>(() => {
    const weeks = analysis.value?.weeks ?? []
    if (!weeks.length) return null
    const dates = weeks.map((week) => week.weekStart.slice(5).replace('-', '/'))
    return {
      grid: { top: 34, bottom: 54, left: 52, right: 16 },
      dataZoom: dateAxisZoomOptions(),
      legend: {
        top: 0,
        itemWidth: 12,
        itemHeight: 8,
        textStyle: { fontSize: 11 },
      },
      tooltip: {
        trigger: 'axis',
        valueFormatter: (value: unknown) => `${Math.round(Number(value))} kcal`,
      },
      xAxis: {
        type: 'category',
        data: dates,
        axisLine: { show: false },
        axisTick: { show: false },
        axisLabel: { fontSize: 10, hideOverlap: true },
      },
      yAxis: {
        type: 'value',
        axisLine: { show: false },
        axisTick: { show: false },
        splitLine: { lineStyle: { type: 'dashed' } },
        axisLabel: { fontSize: 10 },
      },
      series: [
        {
          name: '脂肪供能',
          type: 'bar',
          stack: 'fuel',
          data: weeks.map((week) => week.fuel.fatKcal),
          barMaxWidth: 26,
          itemStyle: { color: '#FF9F0A' },
        },
        {
          name: '碳水供能',
          type: 'bar',
          stack: 'fuel',
          data: weeks.map((week) => week.fuel.carbKcal),
          barMaxWidth: 26,
          itemStyle: { color: '#32ADE6' },
        },
        {
          name: '蛋白质供能',
          type: 'bar',
          stack: 'fuel',
          data: weeks.map((week) => week.fuel.proteinKcal),
          barMaxWidth: 26,
          itemStyle: { color: '#BF5AF2', borderRadius: [5, 5, 0, 0] },
        },
      ],
    }
  })

  return { balanceOption, compositionOption, fuelOption }
}
