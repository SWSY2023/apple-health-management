<script setup lang="ts">
import { computed } from 'vue'
import AppIcon from '@/components/AppIcon.vue'
import GlassChart from '@/components/GlassChart.vue'
import LiquidSegment from '@/components/LiquidSegment.vue'
import { formatFixedNumber, formatSignedNumber } from '@/lib/format'
import { useFatLossDashboard } from './useFatLossDashboard'
import { balanceUnits, compositionUnits, useFatLossCharts } from './useFatLossCharts'

const {
  rangeDays,
  rangeItems,
  selectedRangeLabel,
  loading,
  hasDashboardData,
  error,
  overview,
  ledgers,
  analysis,
  loadData,
  setRange,
} = useFatLossDashboard()
const { balanceOption, compositionOption, fuelOption } = useFatLossCharts(ledgers, analysis)
const recentBalance = computed(() => overview.value?.last7.avgBalanceKcal ?? null)

const compositionCards = computed(() => {
  const latest = overview.value?.latest
  const delta = overview.value?.delta30
  return [
    {
      key: 'weight',
      label: '体重',
      icon: 'scale',
      value: latest?.weightKg,
      unit: 'kg',
      delta: delta?.weightKg,
      digits: 1,
    },
    {
      key: 'fat',
      label: '体脂率（已归一化）',
      icon: 'droplet',
      value: latest?.fatPct,
      unit: '%',
      delta: delta?.fatPct,
      digits: 1,
    },
    {
      key: 'lean',
      label: '去脂体重',
      icon: 'muscle',
      value: latest?.leanKg,
      unit: 'kg',
      delta: delta?.leanKg,
      digits: 1,
    },
  ]
})

const energyCards = computed(() => [
  {
    key: 'tdee',
    label: '近7天日均消耗',
    icon: 'flame',
    value: overview.value?.last7.avgTdeeKcal,
    unit: 'kcal',
  },
  {
    key: 'intake',
    label: '近7天摄入估算均值',
    icon: 'download',
    value: overview.value?.last7.avgIntakeKcal,
    unit: 'kcal/日',
  },
  {
    key: 'balance',
    label: '近7天盈亏估算均值',
    icon: 'zap',
    value: recentBalance.value,
    unit: 'kcal/日',
    signed: true,
  },
  {
    key: 'workout',
    label: '近7天运动消耗',
    icon: 'run',
    value: overview.value?.last7.workoutKcal,
    unit: 'kcal',
  },
])

const summaryNumbers = computed(() => {
  const summary = analysis.value?.summary
  if (!summary) return []
  return [
    {
      key: 'tdee',
      label: '维持热量 TDEE',
      value: summary.maintenanceTdeeKcal,
      unit: 'kcal/日',
      hint: '区间内日均总消耗',
    },
    {
      key: 'intake',
      label: '估计摄入',
      value: summary.avgIntakeKcal,
      unit: 'kcal/日',
      hint: `28 天滚动估算的区间均值（${summary.intakeEstimateDays} 天有估算）`,
    },
    {
      key: 'balance',
      label: '日均热量盈亏',
      value: summary.avgBalanceKcal,
      unit: 'kcal/日',
      hint: '正=盈余，负=缺口',
      signed: true,
    },
    {
      key: 'fatshare',
      label: '减重中脂肪能量占比',
      value: summary.fatLossEnergyShare,
      unit: '%',
      hint: '越高说明掉肌肉越少',
    },
    {
      key: 'fatchange',
      label: '脂肪质量变化',
      value: summary.fatMassChangeKg,
      unit: 'kg',
      hint: '区间首尾对比',
      signed: true,
      digits: 2,
    },
    {
      key: 'leanchange',
      label: '去脂体重变化',
      value: summary.leanChangeKg,
      unit: 'kg',
      hint: '区间首尾对比',
      signed: true,
      digits: 2,
    },
  ]
})

const adviceIcons: Record<string, string> = {
  good: 'check',
  info: 'info',
  warn: 'alert',
  alert: 'shield',
}
</script>

<template>
  <div class="fatloss-view" :aria-busy="loading">
    <header class="page-heading">
      <div>
        <h1>减脂管理</h1>
        <p>摄入与盈亏按 28 天滚动估算，概览取最近 7 天的有效估算均值。</p>
      </div>
      <LiquidSegment
        class="fatloss-range"
        :model-value="rangeDays"
        :items="rangeItems"
        label="分析区间"
        @update:model-value="setRange"
      />
    </header>

    <div v-if="loading" class="fatloss-loading" role="status" aria-live="polite">
      <span class="fatloss-spinner" aria-hidden="true" />
      <span>
        {{ hasDashboardData ? `正在加载${selectedRangeLabel}的数据…` : '正在加载减脂数据…' }}
      </span>
      <span v-if="hasDashboardData" class="muted"> 暂时保留当前图表，加载完成后更新 </span>
    </div>

    <div v-if="error" class="state-message fatloss-alert" role="alert">
      <AppIcon name="alert" :size="20" />
      <span>{{ error }}</span>
      <button type="button" class="fatloss-retry" @click="loadData">重试</button>
    </div>

    <div v-if="loading && !hasDashboardData" class="surface initial-loading" role="status">
      <span class="fatloss-spinner" aria-hidden="true" />
      <strong>正在准备减脂分析</strong>
      <span class="muted">较长日期范围可能需要多一点时间</span>
    </div>

    <div v-show="hasDashboardData || (!loading && !error)" class="fatloss-content">
      <section class="metrics-grid composition-grid" aria-label="最新体成分">
        <article v-for="card in compositionCards" :key="card.key" class="surface metric-card">
          <div class="metric-topline">
            <span class="metric-icon"><AppIcon :name="card.icon" :size="19" /></span>
            <span class="metric-label">{{ card.label }}</span>
          </div>
          <p class="metric-value">
            {{ card.value == null ? '—' : formatFixedNumber(card.value, card.digits)
            }}<span>{{ card.unit }}</span>
          </p>
          <p class="muted metric-foot">
            <template v-if="card.delta != null">
              近30天 {{ formatSignedNumber(card.delta, card.digits) }} {{ card.unit }}
            </template>
            <template v-else>等待测量数据</template>
          </p>
        </article>
        <article class="surface metric-card energy-hero">
          <div class="metric-topline">
            <span class="metric-icon"><AppIcon name="target" :size="19" /></span>
            <span class="metric-label">近7天热量平衡</span>
          </div>
          <p class="metric-value balance-value">
            <template v-if="recentBalance != null">
              {{ formatSignedNumber(recentBalance) }}
              <span>kcal/日</span>
            </template>
            <template v-else>—</template>
          </p>
          <p
            v-if="recentBalance != null"
            class="muted metric-foot"
            :class="{
              'balance-good': recentBalance < -100,
              'balance-bad': recentBalance > 150,
            }"
          >
            {{
              recentBalance > 150
                ? '估算有热量盈余'
                : recentBalance < -700
                  ? '估算热量缺口偏大'
                  : recentBalance < -100
                    ? '估算有热量缺口'
                    : '估算接近收支平衡'
            }}
          </p>
          <p v-else class="muted metric-foot">体重或能耗记录不足</p>
        </article>
      </section>

      <section class="metrics-grid energy-grid" aria-label="近7天热量结构">
        <article v-for="card in energyCards" :key="card.key" class="surface energy-card">
          <span class="energy-icon"><AppIcon :name="card.icon" :size="17" /></span>
          <div class="energy-copy">
            <span class="energy-label">{{ card.label }}</span>
            <strong class="energy-value">
              {{ card.value == null ? '—' : formatSignedNumber(card.value) }}
              <em>{{ card.unit }}</em>
            </strong>
          </div>
        </article>
      </section>

      <section class="surface chart-card" aria-labelledby="balance-heading">
        <div class="section-topline">
          <div>
            <h2 id="balance-heading" class="section-title">每日能量账本</h2>
          </div>
        </div>
        <p class="muted chart-note">
          堆叠柱显示当天消耗。每个折线点显示截至该日的 28 天日均估算，数据不足时留空。
          盈亏为正代表盈余，为负代表缺口。拖动底部滑块浏览数据，滚轮缩放，拖动图表平移。
        </p>
        <GlassChart
          :option="balanceOption"
          :legend-axis-units="balanceUnits"
          aria-label="每日消耗与 28 天滚动日均摄入、盈亏估算趋势图"
        />
      </section>

      <section class="surface chart-card" aria-labelledby="composition-heading">
        <div class="section-topline">
          <div>
            <h2 id="composition-heading" class="section-title">体成分趋势（归一化后）</h2>
          </div>
        </div>
        <GlassChart
          :option="compositionOption"
          :legend-axis-units="compositionUnits"
          aria-label="体重、去脂体重与体脂率趋势图"
        />
        <p class="muted chart-note chart-hint">拖动底部滑块浏览数据，滚轮缩放，拖动图表平移。</p>
      </section>

      <section
        v-if="analysis?.summary.workoutCount"
        class="surface chart-card"
        aria-labelledby="fuel-heading"
      >
        <div class="section-topline">
          <div>
            <h2 id="fuel-heading" class="section-title">运动供能拆分（按周）</h2>
          </div>
          <span class="muted section-note">
            共 {{ analysis.summary.workoutCount }} 次运动 ·
            {{ formatFixedNumber(analysis.summary.workoutMinutes) }} 分钟
          </span>
        </div>
        <p class="muted chart-note">拖动底部滑块浏览各周，滚轮缩放，拖动图表平移。</p>
        <GlassChart :option="fuelOption" aria-label="每周运动脂肪碳水蛋白质供能堆叠图" />
        <div class="fuel-summary">
          <div class="fuel-total">
            <strong>{{ formatFixedNumber(analysis.summary.workoutKcal) }}</strong>
            <span>运动总消耗 kcal</span>
          </div>
          <div class="fuel-split">
            <div class="fuel-split-item fat">
              <strong>{{ analysis.summary.fuel.fatShare ?? '—' }}%</strong>
              <span
                >脂肪供能 {{ formatFixedNumber(analysis.summary.fuel.fatKcal) }} kcal ≈
                {{ formatFixedNumber(analysis.summary.fuel.fatGrams) }} g</span
              >
            </div>
            <div class="fuel-split-item carb">
              <strong>{{ analysis.summary.fuel.carbShare ?? '—' }}%</strong>
              <span>碳水供能 {{ formatFixedNumber(analysis.summary.fuel.carbKcal) }} kcal</span>
            </div>
            <div class="fuel-split-item protein">
              <strong>{{ analysis.summary.fuel.proteinShare ?? '—' }}%</strong>
              <span
                >蛋白质供能 {{ formatFixedNumber(analysis.summary.fuel.proteinKcal) }} kcal ≈
                {{ formatFixedNumber(analysis.summary.fuel.proteinGrams) }} g</span
              >
            </div>
          </div>
        </div>
      </section>

      <section class="surface summary-card" aria-labelledby="summary-heading">
        <div class="section-topline">
          <div>
            <h2 id="summary-heading" class="section-title">区间汇总</h2>
          </div>
          <span v-if="analysis" class="muted section-note">
            {{ analysis.summary.from }} ~ {{ analysis.summary.to }}
          </span>
        </div>
        <div class="summary-grid">
          <div v-for="item in summaryNumbers" :key="item.key" class="summary-item">
            <span class="summary-label">{{ item.label }}</span>
            <strong
              class="summary-value"
              :class="{ positive: item.signed && (item.value ?? 0) > 0 }"
            >
              {{
                item.value == null
                  ? '—'
                  : item.signed
                    ? formatSignedNumber(item.value, item.digits ?? 0)
                    : formatFixedNumber(item.value, item.digits ?? 0)
              }}
              <em>{{ item.unit }}</em>
            </strong>
            <span class="summary-hint">{{ item.hint }}</span>
          </div>
        </div>
      </section>

      <section class="surface advice-card" aria-labelledby="advice-heading">
        <div class="section-topline">
          <div>
            <h2 id="advice-heading" class="section-title">分析与建议</h2>
          </div>
        </div>
        <p v-if="!analysis?.advice.length" class="muted advice-empty">暂无建议，先积累几天数据。</p>
        <ul v-else class="advice-list">
          <li
            v-for="(item, index) in analysis.advice"
            :key="index"
            class="advice-item"
            :data-level="item.level"
          >
            <span class="advice-icon"
              ><AppIcon :name="adviceIcons[item.level] ?? 'info'" :size="17"
            /></span>
            <div class="advice-copy">
              <strong>{{ item.title }}</strong>
              <p>{{ item.detail }}</p>
            </div>
          </li>
        </ul>
      </section>

      <section
        v-if="overview?.normalization.offsets.length"
        class="surface normalization-card"
        aria-labelledby="normalization-heading"
      >
        <div class="section-topline">
          <div>
            <h2 id="normalization-heading" class="section-title">体脂来源归一化</h2>
          </div>
        </div>
        <p class="muted normalization-note">{{ overview.normalization.note }}</p>
        <ul class="normalization-list">
          <li
            v-for="offset in overview.normalization.offsets"
            :key="offset.sourceName"
            :data-reference="offset.sourceName === overview.normalization.referenceSource"
          >
            <strong>{{ offset.sourceName }}</strong>
            <span
              v-if="offset.sourceName === overview.normalization.referenceSource"
              class="ref-badge"
              >基准来源</span
            >
            <span class="muted">
              体脂校正 {{ formatSignedNumber(offset.fatPctOffset, 1) }} pp · 体重校正
              {{ formatSignedNumber(offset.weightKgOffset, 1) }} kg · 同日对照
              {{ offset.overlapDays }} 天
            </span>
          </li>
        </ul>
      </section>
    </div>
  </div>
</template>

<style scoped src="./FatLossView.css"></style>
