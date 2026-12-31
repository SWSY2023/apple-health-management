<script setup lang="ts">
import AppIcon from '@/components/AppIcon.vue'
import HealthTrendChart from '@/components/HealthTrendChart.vue'
import LiquidSegment from '@/components/LiquidSegment.vue'
import { formatMeasurement } from '@/lib/format'
import { useWeightManagement } from './useWeightManagement'

const {
  activeConfig,
  activeMetric,
  activePeriod,
  averageValue,
  changeValue,
  dataError,
  exportRecords,
  latestDate,
  loadData,
  loading,
  metricItems,
  metricRecords,
  newestRecord,
  newestValue,
  periodItems,
  periodRecords,
  rangeValue,
  records,
  selectMetric,
  selectPeriod,
  selectedPeriodLabel,
  tableLimit,
  visibleRecords,
} = useWeightManagement()

function formatDate(date: string, includeYear = false) {
  const parsed = new Date(`${date.slice(0, 10)}T00:00:00+08:00`)
  if (Number.isNaN(parsed.getTime())) return date
  return new Intl.DateTimeFormat('zh-CN', {
    timeZone: 'Asia/Shanghai',
    ...(includeYear ? { year: 'numeric' as const } : {}),
    month: 'long',
    day: 'numeric',
  }).format(parsed)
}
</script>

<template>
  <div class="weight-page" :aria-busy="loading" :style="{ '--active-metric': activeConfig.color }">
    <header class="weight-page-header">
      <div>
        <h1 class="weight-title">让每一份改变，有迹可循。</h1>
      </div>
      <button
        class="glass-button refresh-button"
        type="button"
        :disabled="loading"
        @click="loadData"
      >
        <AppIcon name="refresh" :size="17" :class="{ spinning: loading }" />
        {{ loading ? '正在更新' : '刷新数据' }}
      </button>
    </header>

    <div v-if="dataError" class="surface state-message error-state" role="alert">
      <div class="state-icon"><AppIcon name="alert" :size="24" /></div>
      <h2>暂时无法加载记录</h2>
      <p class="muted">{{ dataError }}</p>
      <button type="button" class="primary-button" @click="loadData">重新加载</button>
    </div>
    <div
      v-else-if="loading && !records.length"
      class="surface state-message initial-loading"
      role="status"
    >
      <div class="state-icon"><AppIcon class="spinning" name="refresh" :size="24" /></div>
      <h2>正在读取你的健康记录</h2>
      <p class="muted">让每一份数据，清晰呈现。</p>
    </div>
    <div v-else-if="!records.length" class="surface state-message empty-state">
      <div class="empty-illustration"><AppIcon name="trend" :size="42" :stroke-width="1.4" /></div>
      <h2>从第一条记录开始</h2>
      <p class="muted">完成首次测量并同步数据后，<br />你的身体变化将在这里慢慢展开。</p>
      <button type="button" class="primary-button" @click="loadData">
        <AppIcon name="refresh" :size="16" />刷新记录
      </button>
    </div>
    <template v-else>
      <div class="trend-controls">
        <LiquidSegment
          class="metric-switch"
          :model-value="activeMetric"
          :items="metricItems"
          label="查看指标"
          @update:model-value="selectMetric"
        />
        <LiquidSegment
          class="period-switch"
          :model-value="activePeriod"
          :items="periodItems"
          label="时间范围"
          @update:model-value="selectPeriod"
        />
      </div>
      <div class="metric-summary">
        <article class="surface summary-card current-summary">
          <div class="summary-label">
            <span>最近{{ activeConfig.label }}</span
            ><AppIcon :name="activeConfig.icon" :size="18" />
          </div>
          <div class="summary-number">
            {{ formatMeasurement(newestValue) }}<span>{{ activeConfig.unit }}</span>
          </div>
          <p class="summary-caption">
            {{ newestRecord ? formatDate(newestRecord.date) + ' 测量' : '所选时间内暂无数据' }}
          </p>
        </article>
        <article class="surface summary-card">
          <div class="summary-label">
            <span>期间平均</span><AppIcon name="activity" :size="18" />
          </div>
          <div class="summary-number">
            {{ formatMeasurement(averageValue) }}<span>{{ activeConfig.unit }}</span>
          </div>
          <p class="summary-caption">{{ metricRecords.length }} 次有效测量</p>
        </article>
        <article class="surface summary-card">
          <div class="summary-label"><span>变化范围</span><AppIcon name="chart" :size="18" /></div>
          <div class="summary-number range-number">
            {{ rangeValue }}<span>{{ activeConfig.unit }}</span>
          </div>
          <p class="summary-caption">所选时间内的最低值与最高值</p>
        </article>
      </div>
      <section class="surface main-trend" aria-labelledby="trend-title">
        <div class="chart-heading">
          <div>
            <h2 id="trend-title" class="section-heading">{{ activeConfig.label }}趋势</h2>
          </div>
          <div v-if="changeValue !== null" class="change-summary">
            <span class="change-value"
              >{{ changeValue > 0 ? '+' : '' }}{{ formatMeasurement(changeValue) }}
              <small>{{
                activeMetric === 'bodyFatPercentage' ? '个百分点' : activeConfig.unit
              }}</small></span
            >
            <span class="muted">较期间首次测量</span>
          </div>
        </div>
        <div v-if="!metricRecords.length" class="metric-empty state-message">
          <AppIcon name="chart" :size="28" />
          <h3>这段时间还没有{{ activeConfig.label }}记录</h3>
          <p class="muted">选择其他指标或更长的时间范围，继续查看。</p>
        </div>
        <HealthTrendChart
          v-else
          :records="periodRecords"
          :field="activeMetric"
          :unit="activeConfig.unit"
        />
        <div class="chart-footnote">
          <span
            ><span class="legend-dot" :style="{ background: activeConfig.color }" />{{
              activeConfig.label
            }}（{{ activeConfig.unit }}）</span
          >
          <span class="muted"
            >{{
              activePeriod === 0
                ? '全部记录'
                : `截至 ${formatDate(latestDate)} 的 ${selectedPeriodLabel}`
            }}
            · 缺失指标不连线</span
          >
        </div>
      </section>
      <section class="surface records-section" aria-labelledby="records-title">
        <div class="records-heading">
          <div>
            <h2 id="records-title" class="section-heading">
              测量记录 <span class="record-count">{{ periodRecords.length }}</span>
            </h2>
            <p class="muted">每次记录，都是更了解自己的开始。</p>
          </div>
          <button type="button" class="glass-button export-button" @click="exportRecords">
            <AppIcon name="download" :size="16" />导出 CSV
          </button>
        </div>
        <div class="table-scroll" role="region" aria-label="测量记录表，可横向滚动" tabindex="0">
          <table>
            <caption class="sr-only">
              所选期间内的测量记录，日期与时间均为上海时区。
            </caption>
            <thead>
              <tr>
                <th scope="col">测量日期</th>
                <th scope="col">体重 <span>kg</span></th>
                <th scope="col">体脂率 <span>%</span></th>
                <th scope="col">去脂体重 <span>kg</span></th>
                <th scope="col">数据来源</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="record in visibleRecords" :key="record.date">
                <th scope="row">
                  <span class="record-date">{{ formatDate(record.date, true) }}</span>
                </th>
                <td :class="{ 'highlight-cell': activeMetric === 'bodyWeight' }">
                  {{ formatMeasurement(record.bodyWeight) }}
                </td>
                <td :class="{ 'highlight-cell': activeMetric === 'bodyFatPercentage' }">
                  {{ formatMeasurement(record.bodyFatPercentage) }}
                </td>
                <td :class="{ 'highlight-cell': activeMetric === 'leanBodyMass' }">
                  {{ formatMeasurement(record.leanBodyMass) }}
                </td>
                <td>
                  <span class="source-label">{{ record.source || '健康数据' }}</span>
                </td>
              </tr>
            </tbody>
          </table>
        </div>
        <div class="records-footer">
          <span class="muted">
            显示 {{ visibleRecords.length }} / {{ periodRecords.length }} 条
          </span>
          <button
            v-if="visibleRecords.length < periodRecords.length"
            type="button"
            class="more-records"
            @click="tableLimit += 20"
          >
            查看更多<AppIcon name="chevron-down" :size="15" />
          </button>
          <button
            v-else-if="tableLimit > 10 && periodRecords.length > 10"
            type="button"
            class="more-records"
            @click="tableLimit = 10"
          >
            收起记录<AppIcon name="chevron-down" class="rotate-icon" :size="15" />
          </button>
        </div>
      </section>
      <p class="tracking-note muted">
        <AppIcon name="info" :size="15" />趋势由实际测量记录生成，日常波动很自然，持续观察更有意义。
      </p>
    </template>
  </div>
</template>

<style scoped src="./WeightManagementView.css"></style>
<style scoped src="./WeightManagementResponsive.css"></style>
