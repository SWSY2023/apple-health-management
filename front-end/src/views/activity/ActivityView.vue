<script setup lang="ts">
import { getRequestErrorMessage } from '@/api/client'
import { formatNumber } from '@/lib/format'
import { computed, ref, watch } from 'vue'
import AppIcon from '@/components/AppIcon.vue'
import GlassChart, { type ChartOption } from '@/components/GlassChart.vue'
import LiquidSegment from '@/components/LiquidSegment.vue'
import { appleApi, workoutLabel, type AppleDailyAggregate, type AppleWorkout } from '@/api/apple'

const TYPE_STEPS = 'HKQuantityTypeIdentifierStepCount'
const TYPE_ACTIVE = 'HKQuantityTypeIdentifierActiveEnergyBurned'
const TYPE_DISTANCE = 'HKQuantityTypeIdentifierDistanceWalkingRunning'
const TYPE_EXERCISE = 'HKQuantityTypeIdentifierAppleExerciseTime'
const METRICS = [
  { type: TYPE_STEPS, label: '日均步数', icon: 'footsteps', unit: '步', digits: 0 },
  { type: TYPE_ACTIVE, label: '日均活动消耗', icon: 'flame', unit: 'kcal', digits: 0 },
  { type: TYPE_DISTANCE, label: '日均步行与跑步距离', icon: 'run', unit: 'km', digits: 2 },
  { type: TYPE_EXERCISE, label: '日均锻炼时长', icon: 'clock', unit: '分钟', digits: 0 },
]
const activityUnits = ['步', 'kcal'] as const
const shanghaiCalendar = new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' })

const RANGE_OPTIONS = [
  { value: 14, label: '近14天' },
  { value: 30, label: '近30天' },
  { value: 90, label: '近90天' },
]
const rangeDays = ref(30)
const loading = ref(false)
const dailyError = ref('')
const workoutError = ref('')
const daily = ref<AppleDailyAggregate[]>([])
const workouts = ref<AppleWorkout[]>([])
const dateRange = computed(() => {
  const to = shanghaiCalendar.format(new Date())
  const end = new Date(`${to}T00:00:00Z`)
  const dates = Array.from({ length: rangeDays.value }, (_, index) => {
    const date = new Date(end)
    date.setUTCDate(date.getUTCDate() + index - rangeDays.value + 1)
    return date.toISOString().slice(0, 10)
  })
  return { from: dates[0]!, to, dates }
})

const dailyMap = computed(() => {
  const map = new Map<string, Map<string, number>>()
  for (const row of daily.value) {
    if (row.sum == null) continue
    const metrics = map.get(row.date)
    if (metrics) metrics.set(row.type, row.sum)
    else map.set(row.date, new Map([[row.type, row.sum]]))
  }
  return map
})

const cards = computed(() =>
  METRICS.map((metric) => {
    let total = 0
    let days = 0
    for (const metrics of dailyMap.value.values()) {
      const value = metrics.get(metric.type)
      if (value == null) continue
      total += value
      days++
    }
    return { ...metric, days, value: days ? total / days : null }
  }),
)

const chartOption = computed<ChartOption | null>(() => {
  const { dates } = dateRange.value
  const steps = dates.map((date) => dailyMap.value.get(date)?.get(TYPE_STEPS) ?? null)
  const energy = dates.map((date) => dailyMap.value.get(date)?.get(TYPE_ACTIVE) ?? null)
  if (steps.every((value) => value === null) && energy.every((value) => value === null)) return null
  const style = getComputedStyle(document.documentElement)
  const accent = style.getPropertyValue('--accent').trim() || '#007aff'
  const fatColor = style.getPropertyValue('--metric-fat').trim() || '#b923d1'
  return {
    grid: { top: 24, bottom: 26, left: 46, right: 46 },
    tooltip: { trigger: 'axis' },
    xAxis: {
      type: 'category',
      data: dates,
      axisLine: { show: false },
      axisTick: { show: false },
      axisLabel: { fontSize: 10, hideOverlap: true, formatter: (date: string) => date.slice(5) },
    },
    yAxis: [
      {
        type: 'value',
        name: '步数',
        nameGap: 8,
        nameTextStyle: { fontSize: 10 },
        axisLine: { show: false },
        axisTick: { show: false },
        splitLine: { lineStyle: { type: 'dashed' } },
      },
      {
        type: 'value',
        name: activityUnits[1],
        nameGap: 8,
        nameTextStyle: { fontSize: 10 },
        axisLine: { show: false },
        axisTick: { show: false },
        splitLine: { show: false },
      },
    ],
    series: [
      {
        name: '步数',
        type: 'bar',
        data: steps,
        barMaxWidth: 16,
        itemStyle: { color: accent, borderRadius: [5, 5, 0, 0] },
      },
      {
        name: '活动消耗',
        type: 'line',
        yAxisIndex: 1,
        data: energy,
        smooth: true,
        connectNulls: false,
        symbol: 'circle',
        symbolSize: 4,
        itemStyle: { color: fatColor },
        lineStyle: { color: fatColor, width: 2.5 },
      },
    ],
  }
})

const recentWorkouts = computed(() => workouts.value.slice(0, 24))

function formatDuration(seconds: number | null) {
  if (seconds == null) return '—'
  const minutes = Math.round(seconds / 60)
  if (minutes < 60) return `${minutes} 分钟`
  return `${Math.floor(minutes / 60)} 小时 ${minutes % 60} 分`
}

function formatTime(value: string | null | undefined) {
  if (!value) return '—'
  const date = new Date(value)
  return Number.isNaN(date.getTime())
    ? '—'
    : new Intl.DateTimeFormat('zh-CN', {
        timeZone: 'Asia/Shanghai',
        month: 'numeric',
        day: 'numeric',
        hour: '2-digit',
        minute: '2-digit',
        hour12: false,
      }).format(date)
}

watch(
  dateRange,
  async ({ from, to }, _previous, onCleanup) => {
    let current = true
    onCleanup(() => {
      current = false
    })
    loading.value = true
    dailyError.value = ''
    workoutError.value = ''
    daily.value = []
    workouts.value = []
    const [dailyResult, workoutResult] = await Promise.allSettled([
      appleApi.getDaily(
        METRICS.map((metric) => metric.type),
        from,
        to,
      ),
      appleApi.getWorkouts({ from, to, limit: 60 }),
    ])
    if (!current) return
    if (dailyResult.status === 'fulfilled') daily.value = dailyResult.value
    else dailyError.value = getRequestErrorMessage(dailyResult.reason)
    if (workoutResult.status === 'fulfilled') workouts.value = workoutResult.value.items
    else workoutError.value = getRequestErrorMessage(workoutResult.reason)
    loading.value = false
  },
  { immediate: true },
)
</script>

<template>
  <div class="activity-view">
    <header class="page-heading">
      <div>
        <h1>运动活动</h1>
        <p>来自 Apple Watch 与 iPhone 的步数、活动消耗和每一次运动记录。</p>
        <p class="activity-period">
          <time :datetime="dateRange.from">{{ dateRange.from }}</time> 至
          <time :datetime="dateRange.to">{{ dateRange.to }}</time> · 北京时间
        </p>
      </div>
      <LiquidSegment
        class="activity-range"
        :model-value="rangeDays"
        :items="RANGE_OPTIONS"
        label="统计区间"
        @update:model-value="rangeDays = Number($event)"
      />
    </header>

    <div v-if="dailyError || workoutError" class="state-message activity-alert" role="alert">
      <AppIcon name="alert" :size="20" />
      <div>
        <div v-if="dailyError">活动统计加载失败：{{ dailyError }}</div>
        <div v-if="workoutError">运动记录加载失败：{{ workoutError }}</div>
      </div>
    </div>

    <section class="metrics-grid" aria-label="活动汇总" :aria-busy="loading">
      <article v-for="card in cards" :key="card.type" class="surface metric-card">
        <div class="metric-topline">
          <span class="metric-icon"><AppIcon :name="card.icon" :size="19" /></span>
          <span class="metric-label">{{ card.label }}</span>
        </div>
        <p class="metric-value">
          {{ formatNumber(card.value, card.digits) }}<span v-if="card.days">{{ card.unit }}</span>
        </p>
        <p class="muted metric-foot">
          {{
            loading
              ? '正在加载'
              : dailyError
                ? '暂时无法读取'
                : card.days
                  ? `有记录 ${card.days} 天`
                  : '区间内无记录'
          }}
        </p>
      </article>
    </section>

    <section
      class="surface chart-card"
      aria-labelledby="activity-chart-heading"
      :aria-busy="loading"
    >
      <div class="section-topline">
        <div>
          <h2 id="activity-chart-heading" class="section-title">步数与活动消耗</h2>
          <p v-if="chartOption" class="muted chart-note">步数按采样区间合并来源，缺测日期留空。</p>
        </div>
      </div>
      <GlassChart
        v-if="chartOption"
        :option="chartOption"
        :legend-axis-units="activityUnits"
        :aria-label="`近${rangeDays}天步数与活动消耗趋势图`"
      />
      <p v-else-if="loading" class="muted empty-message" role="status">正在加载活动统计…</p>
      <p v-else class="muted empty-message">
        {{ dailyError ? '暂时无法显示活动趋势。' : '该区间暂无步数或活动消耗记录。' }}
      </p>
    </section>

    <section class="surface workouts-card" aria-labelledby="workouts-heading" :aria-busy="loading">
      <div class="section-topline">
        <div>
          <h2 id="workouts-heading" class="section-title">运动记录</h2>
        </div>
        <span v-if="!loading && !workoutError" class="muted workouts-count">
          近 {{ rangeDays }} 天 {{ workouts.length }} 次
        </span>
      </div>
      <p v-if="!recentWorkouts.length" class="muted empty-message">
        {{
          loading
            ? '正在加载运动记录…'
            : workoutError
              ? '暂时无法显示运动记录。'
              : '该区间暂无运动记录。'
        }}
      </p>
      <ul v-else class="workouts-list">
        <li v-for="workout in recentWorkouts" :key="workout.id" class="workout-row">
          <span class="workout-icon" :data-type="workout.activityType">
            <AppIcon
              :name="
                workout.activityType.includes('Strength') || workout.activityType.includes('Core')
                  ? 'dumbbell'
                  : workout.activityType === 'HKWorkoutActivityTypeCycling'
                    ? 'zap'
                    : 'run'
              "
              :size="18"
            />
          </span>
          <div class="workout-main">
            <strong>{{ workoutLabel(workout.activityType) }}</strong>
            <span class="muted">{{ formatTime(workout.startAt) }} · {{ workout.source }}</span>
          </div>
          <div class="workout-stats">
            <span
              ><AppIcon name="clock" :size="13" />{{ formatDuration(workout.durationSec) }}</span
            >
            <span v-if="workout.totalDistanceKm != null"
              ><AppIcon name="footsteps" :size="13" />{{
                formatNumber(workout.totalDistanceKm, 2)
              }}
              km</span
            >
          </div>
        </li>
      </ul>
    </section>
  </div>
</template>

<style scoped src="./ActivityView.css"></style>
