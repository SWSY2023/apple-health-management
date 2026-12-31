<script setup lang="ts">
import { getRequestErrorMessage } from '@/api/client'
import { isoDaysAgo } from '@/lib/dates'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import AppIcon from '@/components/AppIcon.vue'
import GlassChart, { type ChartOption } from '@/components/GlassChart.vue'
import LiquidSegment from '@/components/LiquidSegment.vue'
import { appleApi, SLEEP_STAGE_LABELS, type AppleSleepNight } from '@/api/apple'

const RANGE_OPTIONS = [
  { days: 14, label: '近14天' },
  { days: 30, label: '近30天' },
  { days: 90, label: '近90天' },
]
const rangeItems = RANGE_OPTIONS.map(({ days, label }) => ({ value: days, label }))
const rangeDays = ref(30)
const loading = ref(false)
const error = ref('')
const nights = ref<AppleSleepNight[]>([])
let disposed = false

const STAGE_ORDER = ['asleepDeep', 'asleepCore', 'asleepREM', 'asleepUnspecified', 'awake'] as const
const STAGE_COLORS: Record<string, string> = {
  asleepDeep: '#5E5CE6',
  asleepCore: '#0A84FF',
  asleepREM: '#BF5AF2',
  asleepUnspecified: '#64D2FF',
  awake: '#FF9F0A',
}

const sortedNights = computed(() =>
  [...nights.value].sort((left, right) => left.date.localeCompare(right.date)),
)

const stats = computed(() => {
  const withSleep = sortedNights.value.filter((night) => night.asleepMinutes > 0)
  if (!withSleep.length) {
    return { avgAsleep: 0, avgDeep: 0, avgRem: 0, days: 0 }
  }
  let asleep = 0
  let deep = 0
  let rem = 0
  for (const night of withSleep) {
    asleep += night.asleepMinutes
    deep += night.stages.asleepDeep ?? 0
    rem += night.stages.asleepREM ?? 0
  }
  const days = withSleep.length
  return {
    avgAsleep: asleep / days,
    avgDeep: deep / days,
    avgRem: rem / days,
    days,
  }
})

const latest = computed(
  () => [...sortedNights.value].reverse().find((night) => night.asleepMinutes > 0) ?? null,
)

function formatHours(minutes: number | null | undefined) {
  if (minutes == null || !Number.isFinite(minutes) || minutes <= 0) return '—'
  const hours = Math.floor(minutes / 60)
  const mins = Math.round(minutes % 60)
  return hours ? `${hours}小时${mins ? `${mins}分` : ''}` : `${mins}分钟`
}

const chartOption = computed<ChartOption | null>(() => {
  const dates = sortedNights.value.map((night) => night.date)
  if (!dates.length) return null
  return {
    grid: { top: 30, bottom: 26, left: 50, right: 16 },
    legend: {
      show: true,
      top: 0,
      itemWidth: 12,
      itemHeight: 8,
      textStyle: { fontSize: 11 },
    },
    tooltip: {
      trigger: 'axis',
      valueFormatter: (value: unknown) => `${Math.round(Number(value))} 分钟`,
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
      axisLabel: {
        fontSize: 10,
        formatter: (value: number) => `${Math.round(value / 60)}h`,
      },
    },
    series: STAGE_ORDER.filter((stage) =>
      sortedNights.value.some((night) => (night.stages[stage] ?? 0) > 0),
    ).map((stage) => ({
      name: SLEEP_STAGE_LABELS[stage] ?? stage,
      type: 'bar' as const,
      stack: 'sleep',
      data: sortedNights.value.map((night) => night.stages[stage] ?? 0),
      barMaxWidth: 18,
      itemStyle: {
        color: STAGE_COLORS[stage],
        borderRadius: stage === 'awake' ? [4, 4, 0, 0] : 0,
      },
    })),
  }
})

const cards = computed(() => [
  {
    key: 'asleep',
    label: '昨晚睡眠',
    icon: 'moon-stars',
    value: formatHours(latest.value?.asleepMinutes),
  },
  { key: 'avg', label: '日均睡眠时长', icon: 'clock', value: formatHours(stats.value.avgAsleep) },
  { key: 'deep', label: '日均深睡', icon: 'bed', value: formatHours(stats.value.avgDeep) },
  { key: 'rem', label: '日均 REM', icon: 'moon-stars', value: formatHours(stats.value.avgRem) },
])

async function loadData() {
  if (loading.value) return
  loading.value = true
  error.value = ''
  try {
    nights.value = await appleApi.getSleep(isoDaysAgo(rangeDays.value))
  } catch (cause) {
    if (!disposed) error.value = getRequestErrorMessage(cause)
  } finally {
    loading.value = false
  }
}

function setRange(value: string | number) {
  rangeDays.value = Number(value)
  void loadData()
}

onMounted(() => void loadData())
onBeforeUnmount(() => {
  disposed = true
})
</script>

<template>
  <div class="sleep-view">
    <header class="page-heading">
      <div>
        <h1>睡眠</h1>
        <p>每晚睡眠结构与时长，数据来自 Apple Watch 的睡眠分期记录。</p>
      </div>
      <LiquidSegment
        class="sleep-range"
        :model-value="rangeDays"
        :items="rangeItems"
        label="统计区间"
        @update:model-value="setRange"
      />
    </header>

    <div v-if="error" class="state-message sleep-alert" role="alert">
      <AppIcon name="alert" :size="20" /><span>{{ error }}</span>
    </div>

    <section class="metrics-grid" aria-label="睡眠汇总">
      <article v-for="card in cards" :key="card.key" class="surface metric-card">
        <div class="metric-topline">
          <span class="metric-icon"><AppIcon :name="card.icon" :size="19" /></span>
          <span class="metric-label">{{ card.label }}</span>
        </div>
        <p class="metric-value">{{ card.value }}</p>
        <p class="muted metric-foot">统计 {{ stats.days }} 个夜晚</p>
      </article>
    </section>

    <section class="surface chart-card" aria-labelledby="sleep-chart-heading">
      <div class="section-topline">
        <div>
          <h2 id="sleep-chart-heading" class="section-title">每晚睡眠结构</h2>
        </div>
      </div>
      <p v-if="!sortedNights.length && !loading" class="muted sleep-empty">
        还没有睡眠数据。佩戴 Apple Watch 睡觉，或在 iPhone 健康App 中开启睡眠专注模式后同步。
      </p>
      <GlassChart v-else :option="chartOption" :aria-label="`近${rangeDays}天睡眠分期图`" />
    </section>

    <section class="surface nights-card" aria-labelledby="nights-heading">
      <div class="section-topline">
        <div>
          <h2 id="nights-heading" class="section-title">每晚明细</h2>
        </div>
      </div>
      <p v-if="!sortedNights.length" class="muted nights-empty">暂无数据。</p>
      <ul v-else class="nights-list">
        <li
          v-for="night in [...sortedNights].reverse().slice(0, 20)"
          :key="night.date"
          class="night-row"
        >
          <span class="night-date">{{ night.date }}</span>
          <div class="night-bars" aria-hidden="true">
            <span
              v-for="stage in STAGE_ORDER"
              :key="stage"
              class="night-segment"
              :style="{
                width: `${((night.stages[stage] ?? 0) / Math.max(1, night.totalMinutes)) * 100}%`,
                background: STAGE_COLORS[stage],
              }"
            />
          </div>
          <span class="night-total">{{ formatHours(night.asleepMinutes) }}</span>
        </li>
      </ul>
      <div class="stage-legend" aria-hidden="true">
        <span v-for="stage in STAGE_ORDER" :key="stage" class="legend-item">
          <span class="legend-dot" :style="{ background: STAGE_COLORS[stage] }" />
          {{ SLEEP_STAGE_LABELS[stage] }}
        </span>
      </div>
    </section>
  </div>
</template>

<style scoped src="./SleepView.css"></style>
