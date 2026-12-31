import { request } from './client'

/** 减脂管理模块：能量账本、运动供能拆分与阶段分析。 */

export interface SourceOffset {
  sourceName: string
  fatPctOffset: number
  weightKgOffset: number
  leanKgOffset: number
  overlapDays: number
}

export interface NormalizationReport {
  referenceSource: string
  offsets: SourceOffset[]
  note: string
}

export interface CompositionSnapshot {
  date: string
  weightKg: number | null
  fatPct: number | null
  leanKg: number | null
  source: string | null
  measuredAt: string | null
}

export interface CompositionDelta {
  weightKg: number | null
  fatPct: number | null
  leanKg: number | null
}

export interface WindowStats {
  avgTdeeKcal: number | null
  avgIntakeKcal: number | null
  avgBalanceKcal: number | null
  workoutKcal: number | null
  energyDays: number
  intakeDays: number
}

export interface FatLossOverview {
  latest: CompositionSnapshot | null
  sevenDaysAgo: CompositionSnapshot | null
  delta7: CompositionDelta | null
  thirtyDaysAgo: CompositionSnapshot | null
  delta30: CompositionDelta | null
  last7: WindowStats
  last30: WindowStats
  normalization: NormalizationReport
  dataFrom: string | null
  dataTo: string | null
}

export interface DailyLedger {
  date: string
  /** 基础代谢率：由平滑后去脂体重按 Katch-McArdle(370+21.6×LBM) 推算，与米家口径一致 */
  basalKcal: number | null
  /** 活动消耗：手表总消耗 − 基础代谢（手表静息模型高出的部分也计入此处） */
  activeKcal: number | null
  expenditureKcal: number | null
  workoutKcal: number | null
  workoutCount: number
  weightKg: number | null
  fatPct: number | null
  leanKg: number | null
  estimatedIntakeKcal: number | null
  balanceKcal: number | null
}

export interface DailyLedgers {
  days: DailyLedger[]
  normalization: NormalizationReport
  restingHeartRate: number
}

export interface FuelSplit {
  fatKcal: number | null
  carbKcal: number | null
  proteinKcal: number | null
  fatGrams: number | null
  carbGrams: number | null
  proteinGrams: number | null
  fatShare: number | null
  carbShare: number | null
  proteinShare: number | null
}

export interface WorkoutFuelItem {
  id: number
  date: string
  activityType: string
  startAt: string
  durationMin: number
  kcal: number
  relativeIntensity: number
  intensitySource: string
  fuel: FuelSplit
}

export interface FuelAggregate {
  totalKcal: number
  totalMinutes: number
  workouts: number
  totals: FuelSplit
  byType: Array<{ activityType: string; totalKcal: number; totalMinutes: number; fuel: FuelSplit }>
}

export interface WorkoutFuelResponse {
  workouts: WorkoutFuelItem[]
  aggregate: FuelAggregate
  restingHeartRate: number
  maxHeartRate: number
}

export interface WeeklyPeriod {
  weekStart: string
  weekEnd: string
  avgTdeeKcal: number | null
  avgIntakeKcal: number | null
  avgBalanceKcal: number | null
  weightStartKg: number | null
  weightEndKg: number | null
  fatStartPct: number | null
  fatEndPct: number | null
  fatMassDeltaKg: number | null
  leanDeltaKg: number | null
  workoutKcal: number | null
  workoutMinutes: number | null
  workoutCount: number
  fuel: FuelSplit
}

export interface AnalysisSummary {
  from: string
  to: string
  maintenanceTdeeKcal: number | null
  recentTdeeKcal: number | null
  avgIntakeKcal: number | null
  avgBalanceKcal: number | null
  weightChangeKg: number | null
  fatMassChangeKg: number | null
  leanChangeKg: number | null
  fatPctChange: number | null
  weeklyFatMassSlopeKg: number | null
  weeklyLeanSlopeKg: number | null
  fatLossEnergyShare: number | null
  workoutKcal: number | null
  workoutMinutes: number | null
  workoutCount: number
  fuel: FuelSplit
  analysisDays: number
  energyDays: number
  intakeEstimateDays: number
  bodyFatDays: number
}

export interface Advice {
  level: 'good' | 'info' | 'warn' | 'alert'
  title: string
  detail: string
}

export interface Analysis {
  summary: AnalysisSummary
  weeks: WeeklyPeriod[]
  normalization: NormalizationReport
  advice: Advice[]
}

export interface FatLossDashboard {
  overview: FatLossOverview
  daily: DailyLedgers
  analysis: Analysis
}

export const fatlossApi = {
  getOverview: (init: Pick<RequestInit, 'signal'> = {}) =>
    request<FatLossOverview>('/api/fatloss/overview', init),

  getDashboard(range: number | 'all', init: Pick<RequestInit, 'signal'> = {}) {
    const params = range === 'all' ? 'all=true' : `days=${range}`
    return request<FatLossDashboard>(`/api/fatloss/dashboard?${params}`, init)
  },

  getDaily(from: string, to: string) {
    return request<DailyLedgers>(`/api/fatloss/daily?from=${from}&to=${to}`)
  },

  getWorkoutFuel(from: string, to: string, limit = 60) {
    return request<WorkoutFuelResponse>(
      `/api/fatloss/workout-fuel?from=${from}&to=${to}&limit=${limit}`,
    )
  },

  getAnalysis: (days = 90) => request<Analysis>(`/api/fatloss/analysis?days=${days}`),
}
