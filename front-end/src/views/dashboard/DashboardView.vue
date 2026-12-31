<script setup lang="ts">
import { computed } from 'vue'
import AppIcon from '@/components/AppIcon.vue'
import HealthTrendChart from '@/components/HealthTrendChart.vue'
import { formatMeasurement, formatNumber } from '@/lib/format'
import { useAuthStore } from '@/stores/auth'
import { useDashboardData } from './useDashboardData'

const auth = useAuthStore()
const {
  records,
  latest,
  previous,
  recentRecords,
  trendRecords,
  datasetSummary,
  activityCards,
  recordsError,
  syncError,
  loading,
  loadData,
} = useDashboardData()

const todayLabel = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  month: 'long',
  day: 'numeric',
  weekday: 'long',
}).format(new Date())
const greeting = computed(() => {
  const hour = Number(
    new Intl.DateTimeFormat('en', {
      timeZone: 'Asia/Shanghai',
      hour: 'numeric',
      hour12: false,
    }).format(new Date()),
  )
  return hour < 12 ? '上午好' : hour < 18 ? '下午好' : '晚上好'
})
const metrics = computed(() => [
  {
    key: 'weight',
    label: '体重',
    icon: 'weight',
    value: latest.value?.bodyWeight,
    before: previous.value?.bodyWeight,
    unit: 'kg',
    deltaUnit: 'kg',
  },
  {
    key: 'fat',
    label: '体脂率',
    icon: 'droplet',
    value: latest.value?.bodyFatPercentage,
    before: previous.value?.bodyFatPercentage,
    unit: '%',
    deltaUnit: '个百分点',
  },
  {
    key: 'lean',
    label: '去脂体重',
    icon: 'muscle',
    value: latest.value?.leanBodyMass,
    before: previous.value?.leanBodyMass,
    unit: 'kg',
    deltaUnit: 'kg',
  },
])
const trendRange = computed(() => {
  const first = trendRecords.value.at(-1)
  const last = trendRecords.value[0]
  return first && last
    ? first.date.slice(0, 4) === last.date.slice(0, 4)
      ? `${formatDate(first.date)} — ${formatDate(last.date)}`
      : `${first.date} — ${last.date}`
    : '等待你的第一条记录'
})

function delta(value: number | null | undefined, before: number | null | undefined) {
  if (value == null || before == null || !Number.isFinite(value) || !Number.isFinite(before))
    return null
  return Math.round((value - before) * 100) / 100
}
function formatDelta(value: number) {
  return `${value > 0 ? '+' : value < 0 ? '−' : ''}${formatMeasurement(Math.abs(value))}`
}
function formatDate(value: string) {
  const match = /^(\d{4})-(\d{2})-(\d{2})/.exec(value)
  return match ? `${Number(match[2])}月${Number(match[3])}日` : value
}
function formatTimestamp(value: string | null | undefined) {
  if (!value) return '暂无记录'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return '时间不可用'
  return new Intl.DateTimeFormat('zh-CN', {
    timeZone: 'Asia/Shanghai',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false,
  }).format(date)
}
</script>

<template>
  <div class="dashboard" :aria-busy="loading">
    <header class="dashboard-heading">
      <div>
        <p class="date-label">{{ todayLabel }}</p>
        <h1 class="welcome-title">
          {{ greeting }}<span v-if="auth.username">，{{ auth.username }}</span>
        </h1>
      </div>
      <button
        type="button"
        class="glass-button refresh-button"
        :disabled="loading"
        @click="loadData"
      >
        <AppIcon name="refresh" :size="17" :class="{ rotating: loading }" />
        {{ loading ? '正在更新' : '刷新数据' }}
      </button>
    </header>

    <div v-if="recordsError || syncError" class="state-message dashboard-alert" role="alert">
      <AppIcon name="alert" :size="20" />
      <div>
        <p v-if="recordsError">
          身体数据加载失败：{{ recordsError
          }}<span v-if="records.length"> 当前显示上次加载的数据。</span>
        </p>
        <p v-if="syncError">
          数据集状态加载失败：{{ syncError
          }}<span v-if="datasetSummary"> 当前显示上次加载的状态。</span>
        </p>
      </div>
    </div>
    <p v-if="loading" class="sr-only" role="status">正在加载健康数据。</p>

    <section class="metrics-grid" aria-label="最新身体指标">
      <article
        v-for="metric in metrics"
        :key="metric.key"
        class="surface metric-card"
        :class="`metric-${metric.key}`"
      >
        <div class="metric-topline">
          <span class="metric-icon"><AppIcon :name="metric.icon" :size="20" /></span>
          <span class="metric-label">{{ metric.label }}</span>
          <span class="metric-latest">最新</span>
        </div>
        <div v-if="loading && !latest" class="metric-skeleton" aria-label="加载中"></div>
        <p v-else class="metric-value">
          {{ formatMeasurement(metric.value) }}<span>{{ metric.unit }}</span>
        </p>
        <div class="metric-footer">
          <span v-if="delta(metric.value, metric.before) !== null" class="metric-delta">
            <AppIcon
              name="arrow-up-right"
              :size="14"
              :class="{
                'delta-down': delta(metric.value, metric.before)! < 0,
                'delta-flat': delta(metric.value, metric.before) === 0,
              }"
            />
            {{ formatDelta(delta(metric.value, metric.before)!) }} {{ metric.deltaUnit }}
          </span>
          <span class="muted">{{
            delta(metric.value, metric.before) !== null
              ? '较上次测量'
              : latest
                ? '暂无可比较记录'
                : loading
                  ? '正在读取数据'
                  : '暂无测量数据'
          }}</span>
        </div>
      </article>
    </section>

    <section class="activity-quick" aria-label="活力速览">
      <RouterLink
        v-for="card in activityCards"
        :key="card.key"
        :to="card.link"
        class="surface activity-quick-card"
      >
        <span class="activity-quick-icon"><AppIcon :name="card.icon" :size="18" /></span>
        <span class="activity-quick-copy">
          <span class="activity-quick-label">{{ card.label }}</span>
          <strong class="activity-quick-value">{{ card.value }}</strong>
        </span>
        <span class="activity-quick-link muted"
          >{{ card.linkLabel }}<AppIcon name="chevron-right" :size="13"
        /></span>
      </RouterLink>
    </section>

    <div class="overview-grid">
      <section class="surface trend-card" aria-labelledby="trend-heading">
        <div class="section-topline">
          <div>
            <h2 id="trend-heading" class="section-heading">体重趋势</h2>
          </div>
          <router-link to="/weight" class="icon-button trend-link" aria-label="查看完整身体数据趋势"
            ><AppIcon name="arrow-up-right" :size="20"
          /></router-link>
        </div>
        <div class="trend-detail">
          <p class="muted">{{ trendRange }}</p>
          <span v-if="trendRecords.length" class="range-badge"
            >最近 {{ trendRecords.length }} 次</span
          >
        </div>
        <div v-if="loading && !records.length" class="chart-placeholder" role="status">
          <span class="loading-orbit"></span>
          <p>正在绘制你的趋势</p>
        </div>
        <div v-else-if="!records.length" class="chart-placeholder">
          <span class="empty-icon"><AppIcon name="trend" :size="30" /></span>
          <h3>{{ recordsError ? '暂时无法显示趋势' : '从第一次记录开始' }}</h3>
          <p>
            {{
              recordsError
                ? '数据加载成功后，趋势会显示在这里。'
                : '完成首次数据上传后，在这里看见身体的变化。'
            }}
          </p>
        </div>
        <HealthTrendChart v-else :records="trendRecords" compact />
        <div class="trend-bottom">
          <span class="trend-dot"></span>体重 <span class="muted">/ kg</span
          ><span class="trend-note muted">关注长期变化，了解自己的节奏</span>
        </div>
      </section>

      <aside class="surface sync-card" aria-labelledby="sync-heading">
        <div class="section-topline">
          <div>
            <h2 id="sync-heading" class="section-heading">记录日常</h2>
          </div>
          <span class="sync-icon"><AppIcon name="activity" :size="22" /></span>
        </div>
        <div class="record-stats">
          <div>
            <strong>{{ datasetSummary ? formatNumber(datasetSummary.recordCount) : '—' }}</strong
            ><span class="muted">健康记录</span>
          </div>
          <span class="stats-divider"></span>
          <div>
            <strong>{{ datasetSummary ? formatNumber(datasetSummary.workoutCount) : '—' }}</strong
            ><span class="muted">运动次数</span>
          </div>
        </div>
        <div class="sync-times">
          <div class="sync-time">
            <span class="time-icon"><AppIcon name="refresh" :size="17" /></span>
            <div>
              <span class="muted">最近导入</span
              ><time>{{
                datasetSummary?.lastSuccessfulImport
                  ? formatTimestamp(datasetSummary.lastSuccessfulImport.finishedAt)
                  : loading
                    ? '正在加载…'
                    : '尚未导入'
              }}</time>
            </div>
          </div>
          <div class="sync-time">
            <span class="time-icon"><AppIcon name="clock" :size="17" /></span>
            <div>
              <span class="muted">数据更新至</span
              ><time>{{
                datasetSummary
                  ? formatTimestamp(datasetSummary.latestAt)
                  : loading
                    ? '正在加载…'
                    : '状态不可用'
              }}</time>
            </div>
          </div>
        </div>
        <div class="sync-footnote">
          <AppIcon name="shield" :size="16" />
          <p>保留日常记录，让每次回顾都有迹可循。</p>
        </div>
      </aside>
    </div>

    <section class="surface records-card" aria-labelledby="records-heading">
      <div class="section-topline records-heading">
        <div>
          <h2 id="records-heading" class="section-heading">最近记录</h2>
        </div>
        <router-link to="/weight" class="all-records-link"
          >查看全部<AppIcon name="arrow-right" :size="16"
        /></router-link>
      </div>
      <div v-if="loading && !records.length" class="table-state" role="status">
        正在加载测量记录…
      </div>
      <div v-else-if="!records.length" class="table-state">
        <AppIcon name="calendar" :size="25" />
        <p>
          {{
            recordsError
              ? '记录暂时无法加载，请稍后刷新重试。'
              : '还没有测量记录，完成首次数据上传后可在这里查看。'
          }}
        </p>
      </div>
      <div
        v-else
        class="table-scroll"
        tabindex="0"
        role="region"
        aria-label="最近测量记录，可横向滚动"
      >
        <table>
          <caption class="sr-only">
            最近
            {{
              recentRecords.length
            }}
            条身体测量记录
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
            <tr v-for="(record, index) in recentRecords" :key="`${record.date}-${index}`">
              <th scope="row">
                <span class="table-date">{{ formatDate(record.date) }}</span
                ><span v-if="index === 0" class="latest-badge">最新</span
                ><span class="table-year">{{ record.date.slice(0, 4) }}</span>
              </th>
              <td class="table-weight">{{ formatMeasurement(record.bodyWeight) }}</td>
              <td>{{ formatMeasurement(record.bodyFatPercentage) }}</td>
              <td>{{ formatMeasurement(record.leanBodyMass) }}</td>
              <td>
                <span class="source-label">{{ record.source || '未标注' }}</span>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>
  </div>
</template>

<style scoped src="./DashboardView.css"></style>
<style scoped src="./DashboardDetails.css"></style>
<style scoped src="./DashboardResponsive.css"></style>
