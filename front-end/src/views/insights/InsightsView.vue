<script setup lang="ts">
import { getRequestErrorMessage } from '@/api/client'
import { formatNumber } from '@/lib/format'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import AppIcon from '@/components/AppIcon.vue'
import GlassChart, { type ChartOption } from '@/components/GlassChart.vue'
import LiquidSegment from '@/components/LiquidSegment.vue'
import { appleApi, type AppleInsightDay, type AppleInsightGroup } from '@/api/apple'
import { useAppearanceStore } from '@/stores/appearance'
import { insightGroups } from './metrics'

const GROUP_ITEMS = [
  { value: 'heart', label: '心肺', icon: 'heart-pulse' },
  { value: 'mobility', label: '步态', icon: 'footsteps' },
  { value: 'running', label: '跑步', icon: 'run' },
  { value: 'hearing', label: '听力', icon: 'activity' },
] satisfies { value: AppleInsightGroup; label: string; icon: string }[]
const RANGE_ITEMS = [
  { value: 14, label: '14 天' },
  { value: 30, label: '30 天' },
  { value: 90, label: '90 天' },
  { value: 365, label: '365 天' },
]
const shanghaiCalendar = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' })

const route = useRoute()
const router = useRouter()
const appearance = useAppearanceStore()
const rangeDays = ref(30)
const historicalEnd = ref<string | null>(null)
const earliestDay = ref<string | null>(null)
const latestDay = ref<string | null>(null)
const summaryLoading = ref(true)
const summaryError = ref('')
const loading = ref(false)
const error = ref('')
const rows = ref<AppleInsightDay[]>([])
const selectedType = ref<string | null>(null)
const retry = ref(0)
let disposed = false

const group = computed(
  () => GROUP_ITEMS.find((item) => item.value === route.query.group)?.value ?? 'heart',
)
const groupMeta = computed(() => insightGroups[group.value])
const selectedMetric = computed(
  () =>
    groupMeta.value.metrics.find((metric) => metric.type === selectedType.value) ??
    groupMeta.value.metrics[0],
)
const rangeEnd = computed(() => historicalEnd.value ?? latestDay.value)
const rangeStart = computed(() => rangeEnd.value && shiftDay(rangeEnd.value, 1 - rangeDays.value))
const canGoBack = computed(() =>
  Boolean(earliestDay.value && rangeStart.value && rangeStart.value > earliestDay.value),
)
const byType = computed(() => {
  const map = new Map<string, AppleInsightDay[]>()
  for (const row of rows.value) {
    const metricRows = map.get(row.type)
    if (metricRows) metricRows.push(row)
    else map.set(row.type, [row])
  }
  for (const metricRows of map.values()) metricRows.sort((a, b) => a.date.localeCompare(b.date))
  return map
})
const cards = computed(() =>
  groupMeta.value.metrics.map((metric) => ({
    ...metric,
    latest: byType.value.get(metric.type)?.at(-1),
  })),
)
const selectedRows = computed(() => byType.value.get(selectedMetric.value.type) ?? [])
const detailRows = computed(() => [...selectedRows.value].reverse())
const periodValue = computed(() => {
  const days = selectedRows.value
  if (!days.length) return null
  if (group.value === 'hearing') return Math.max(...days.map((day) => day.value))
  return days.reduce((sum, day) => sum + day.value, 0) / days.length
})

const chartOption = computed<ChartOption | null>(() => {
  const from = rangeStart.value
  if (!from || !selectedRows.value.length) return null
  const dates = Array.from({ length: rangeDays.value }, (_, index) => shiftDay(from, index))
  const values = new Map(selectedRows.value.map((row) => [row.date, row.value]))
  const metric = selectedMetric.value
  const dark = appearance.isDark
  const muted = dark ? '#a1a1a6' : '#6e6e73'
  const accent = dark ? '#409cff' : '#007aff'
  return {
    grid: { top: 14, bottom: 32, left: 52, right: 18 },
    tooltip: {
      trigger: 'axis',
      valueFormatter: (value: unknown) =>
        typeof value === 'number' ? `${formatNumber(value, metric.digits)} ${metric.unit}` : '—',
    },
    xAxis: {
      type: 'category',
      data: dates,
      boundaryGap: false,
      axisLine: { show: false },
      axisTick: { show: false },
      axisLabel: {
        color: muted,
        fontSize: 11,
        hideOverlap: true,
        formatter: (date: string) => date.slice(5),
      },
    },
    yAxis: {
      type: 'value',
      scale: true,
      minInterval: 10 ** -metric.digits,
      axisLine: { show: false },
      axisTick: { show: false },
      axisLabel: {
        color: muted,
        fontSize: 11,
        formatter: (value: number) => formatNumber(value, metric.digits),
      },
      splitLine: { lineStyle: { type: 'dashed', color: dark ? '#38383a' : '#e5e5ea' } },
    },
    series: [
      {
        name: metric.label,
        type: 'line',
        data: dates.map((date) => values.get(date) ?? null),
        connectNulls: false,
        showSymbol: true,
        symbol: 'circle',
        symbolSize: rangeDays.value > 90 ? 3 : 5,
        itemStyle: { color: accent },
        lineStyle: { color: accent, width: 2 },
      },
    ],
  }
})

function toDay(timestamp: string | null) {
  if (!timestamp) return null
  const date = new Date(timestamp)
  return Number.isNaN(date.getTime()) ? null : shanghaiCalendar.format(date)
}

function shiftDay(day: string, offset: number) {
  const date = new Date(`${day}T00:00:00Z`)
  date.setUTCDate(date.getUTCDate() + offset)
  return date.toISOString().slice(0, 10)
}

async function loadSummary() {
  summaryLoading.value = true
  summaryError.value = ''
  try {
    const summary = await appleApi.getSummary()
    if (disposed) return
    earliestDay.value = toDay(summary.earliestAt)
    latestDay.value = toDay(summary.latestAt)
  } catch (cause) {
    if (!disposed) summaryError.value = getRequestErrorMessage(cause)
  } finally {
    if (!disposed) summaryLoading.value = false
  }
}

function setGroup(value: string | number) {
  if (value !== group.value)
    void router.replace({ query: { ...route.query, group: String(value) } })
}

function shiftRange(direction: -1 | 1) {
  if (!rangeEnd.value || !latestDay.value) return
  const end = shiftDay(rangeEnd.value, direction * rangeDays.value)
  historicalEnd.value = end < latestDay.value ? end : null
}

watch([group, rangeStart, rangeEnd, retry], async ([group, from, to], _previous, onCleanup) => {
  if (!from || !to) return
  const controller = new AbortController()
  onCleanup(() => controller.abort())
  loading.value = true
  error.value = ''
  rows.value = []
  try {
    const result = await appleApi.getInsights(group, from, to, controller.signal)
    if (!controller.signal.aborted) rows.value = result
  } catch (cause) {
    if (!controller.signal.aborted) error.value = getRequestErrorMessage(cause)
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
})

onMounted(() => void loadSummary())
onBeforeUnmount(() => {
  disposed = true
})
</script>

<template>
  <div class="insights-view">
    <header class="page-heading">
      <div>
        <h1>健康统计</h1>
        <p>查看 Apple 健康中记录的心肺与恢复、步态、跑步与听力趋势。</p>
        <p class="insights-context">
          展示导入的原始记录统计，缺测留空；数值按数据单位和日期汇总，不等同于 Apple
          健康的准备指数、异常范围或健康年龄。
        </p>
      </div>
      <LiquidSegment
        :model-value="group"
        :items="GROUP_ITEMS"
        label="统计分类"
        @update:model-value="setGroup"
      />
    </header>

    <div v-if="summaryError || error" class="state-message insights-alert" role="alert">
      <AppIcon name="alert" :size="20" />
      <span>{{ summaryError || error }}</span>
      <button v-if="summaryError" type="button" class="glass-button" @click="loadSummary">
        重试
      </button>
      <button v-else type="button" class="glass-button" @click="retry++">重试</button>
    </div>

    <section
      v-if="summaryLoading || (!latestDay && !summaryError)"
      class="surface chart-card"
      aria-live="polite"
    >
      <p v-if="summaryLoading" class="muted empty-state">正在读取 Apple 健康记录…</p>
      <template v-else>
        <p class="muted empty-state">暂无 Apple 健康记录。</p>
        <RouterLink class="glass-button sync-link" to="/sync">
          <AppIcon name="upload" :size="16" />同步数据
        </RouterLink>
      </template>
    </section>

    <template v-if="rangeStart && rangeEnd">
      <div class="period-toolbar">
        <LiquidSegment
          :model-value="rangeDays"
          :items="RANGE_ITEMS"
          label="统计区间长度"
          @update:model-value="rangeDays = Number($event)"
        />
        <div class="period-navigation" role="group" aria-label="浏览统计区间">
          <button
            type="button"
            class="icon-button"
            aria-label="上一个区间"
            :disabled="!canGoBack"
            @click="shiftRange(-1)"
          >
            <AppIcon name="chevron-left" :size="17" />
          </button>
          <span class="period-date">
            <time :datetime="rangeStart">{{ rangeStart }}</time> 至
            <time :datetime="rangeEnd">{{ rangeEnd }}</time>
          </span>
          <button
            type="button"
            class="icon-button"
            aria-label="下一个区间"
            :disabled="!historicalEnd"
            @click="shiftRange(1)"
          >
            <AppIcon name="chevron-right" :size="17" />
          </button>
          <button
            v-if="historicalEnd"
            type="button"
            class="glass-button latest-button"
            @click="historicalEnd = null"
          >
            回到最新
          </button>
        </div>
      </div>

      <section class="metrics-section" :aria-label="`${groupMeta.label}指标`" :aria-busy="loading">
        <div class="section-topline">
          <h2 class="section-title">{{ groupMeta.label }}</h2>
          <p class="muted note">区间内最近一天 · {{ groupMeta.dailyLabel }}</p>
        </div>
        <div class="metrics-grid">
          <button
            v-for="card in cards"
            :key="card.type"
            type="button"
            class="surface metric-card"
            :aria-pressed="selectedMetric.type === card.type"
            aria-controls="insight-trend"
            @click="selectedType = card.type"
          >
            <span class="metric-topline">
              <span class="metric-icon"><AppIcon :name="groupMeta.icon" :size="18" /></span>
              <span class="metric-label">{{ card.label }}</span>
            </span>
            <span class="metric-value">
              {{ formatNumber(card.latest?.value, card.digits)
              }}<span v-if="card.latest">{{ card.unit }}</span>
            </span>
            <span v-if="card.latest" class="muted metric-foot">
              <time :datetime="card.latest.date">{{ card.latest.date }}</time> ·
              {{ card.latest.samples }} 个样本
            </span>
            <span v-else class="muted metric-foot">{{
              loading ? '正在读取' : error ? '加载失败' : '区间内无记录'
            }}</span>
          </button>
        </div>
      </section>

      <section
        id="insight-trend"
        class="surface chart-card"
        aria-labelledby="insight-trend-heading"
        :aria-busy="loading"
      >
        <div class="section-topline">
          <div>
            <h2 id="insight-trend-heading" class="section-title">{{ selectedMetric.label }}趋势</h2>
            <p class="muted metric-description">{{ selectedMetric.description }}</p>
          </div>
          <div v-if="selectedRows.length" class="chart-summary">
            <span class="muted note">{{
              group === 'hearing' ? '区间最高读数' : '区间日均值'
            }}</span>
            <strong
              >{{ formatNumber(periodValue, selectedMetric.digits) }}
              <span class="muted">{{ selectedMetric.unit }}</span></strong
            >
          </div>
        </div>
        <p v-if="loading" class="muted empty-state" role="status">正在加载统计数据…</p>
        <p v-else-if="error" class="muted empty-state">此区间的统计数据暂时无法显示。</p>
        <p v-else-if="!chartOption" class="muted empty-state">
          这段时间没有{{ selectedMetric.label }}记录。可选择其他日期区间。
        </p>
        <template v-else>
          <GlassChart
            :option="chartOption"
            :aria-label="`${selectedMetric.label}趋势，单位${selectedMetric.unit}`"
          />
          <p class="muted note chart-note">
            {{ rangeDays }} 天中有 {{ selectedRows.length }} 天有记录 ·
            以北京时间统计，缺少记录的日期留空
          </p>
          <details class="daily-details">
            <summary>每日记录</summary>
            <table>
              <thead>
                <tr>
                  <th scope="col">日期</th>
                  <th scope="col">{{ groupMeta.dailyLabel }}（{{ selectedMetric.unit }}）</th>
                  <th scope="col">样本数</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="day in detailRows" :key="day.date">
                  <td>
                    <time :datetime="day.date">{{ day.date }}</time>
                  </td>
                  <td>{{ formatNumber(day.value, selectedMetric.digits) }}</td>
                  <td>{{ formatNumber(day.samples) }}</td>
                </tr>
              </tbody>
            </table>
          </details>
        </template>
      </section>
    </template>
  </div>
</template>

<style scoped src="./InsightsView.css"></style>
