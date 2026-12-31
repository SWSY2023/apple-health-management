import { mutate, request } from './client'

/** Apple Health export dataset: summaries, daily aggregates, sleep, workouts and imports. */

export interface AppleTypeSummary {
  type: string
  kind: 'quantity' | 'category'
  count: number
  earliestAt: string | null
  latestAt: string | null
}

/** 数据集摘要：由导入流程结算（apple_dataset_summary），不在查询路径实时聚合。 */
export interface AppleSummary {
  recordCount: number
  earliestAt: string | null
  latestAt: string | null
  workoutCount: number
  lastSuccessfulImport: {
    id: number
    finishedAt: string | null
    exportDate: string | null
  } | null
}

export interface AppleDailyAggregate {
  date: string
  type: string
  sum: number | null
  avg: number | null
  min: number | null
  max: number | null
  samples: number
}

export type AppleInsightGroup = 'heart' | 'mobility' | 'running' | 'hearing'

export interface AppleInsightDay {
  date: string
  type: string
  value: number
  samples: number
}

export interface AppleRecordPoint {
  type: string
  kind: string
  value: number | null
  rawValue: string
  unit: string | null
  source: string
  device: string | null
  startAt: string
  endAt: string | null
}

export interface AppleSleepNight {
  date: string
  stages: Record<string, number>
  asleepMinutes: number
  totalMinutes: number
  intervals: number
}

export interface AppleWorkout {
  id: number
  activityType: string
  durationSec: number | null
  totalDistanceKm: number | null
  totalEnergyKcal: number | null
  source: string
  device: string | null
  startAt: string
  endAt: string | null
  routePointCount: number
  routeFile: string | null
}

export interface AppleWorkoutDetail extends AppleWorkout {
  createdAt: string | null
  statistics: Array<{
    type: string
    sum: string | null
    average: string | null
    minimum: string | null
    maximum: string | null
    unit: string | null
  }> | null
  events: unknown
  metadata: Record<string, string> | null
}

export interface AppleActivitySummary {
  date: string
  activeEnergy: number | null
  activeEnergyGoal: number | null
  moveTimeMin: number | null
  moveTimeGoalMin: number | null
  exerciseTimeMin: number | null
  exerciseTimeGoalMin: number | null
  standHours: number | null
  standHoursGoal: number | null
}

export interface ImportRun {
  id: number
  fileName: string
  fileSizeBytes: number
  exportDate: string | null
  status: 'RUNNING' | 'SUCCEEDED' | 'FAILED'
  errorMessage: string | null
  counts: Record<string, number> | null
  meInfo: Record<string, string> | null
  startedAt: string
  finishedAt: string | null
}

function dateQuery(from?: string, to?: string) {
  const query = new URLSearchParams()
  if (from) query.set('from', from)
  if (to) query.set('to', to)
  const suffix = query.size ? `?${query}` : ''
  return suffix
}

export const appleApi = {
  getSummary: () => request<AppleSummary>('/api/apple/summary'),

  getDaily(types: string[], from?: string, to?: string) {
    const query = new URLSearchParams({ types: types.join(',') })
    if (from) query.set('from', from)
    if (to) query.set('to', to)
    return request<AppleDailyAggregate[]>(`/api/apple/daily?${query}`)
  },

  getInsights(group: AppleInsightGroup, from: string, to: string, signal?: AbortSignal) {
    const query = new URLSearchParams({ group, from, to })
    return request<AppleInsightDay[]>(`/api/apple/insights?${query}`, { signal })
  },

  getRecords(type: string, from?: string, to?: string, limit = 1000, offset = 0) {
    const query = new URLSearchParams({ type, limit: String(limit), offset: String(offset) })
    if (from) query.set('from', from)
    if (to) query.set('to', to)
    return request<{ limit: number; offset: number; points: AppleRecordPoint[] }>(
      `/api/apple/records?${query}`,
    )
  },

  getSleep(from?: string, to?: string) {
    return request<AppleSleepNight[]>(`/api/apple/sleep${dateQuery(from, to)}`)
  },

  getWorkouts(
    options: { type?: string; from?: string; to?: string; limit?: number; offset?: number } = {},
  ) {
    const query = new URLSearchParams()
    if (options.type) query.set('type', options.type)
    if (options.from) query.set('from', options.from)
    if (options.to) query.set('to', options.to)
    query.set('limit', String(options.limit ?? 50))
    query.set('offset', String(options.offset ?? 0))
    return request<{ limit: number; offset: number; items: AppleWorkout[] }>(
      `/api/apple/workouts?${query}`,
    )
  },

  getWorkoutDetail: (id: number) => request<AppleWorkoutDetail>(`/api/apple/workouts/${id}`),

  getActivitySummaries(from?: string, to?: string) {
    return request<AppleActivitySummary[]>(`/api/apple/activity-summaries${dateQuery(from, to)}`)
  },

  getImportRuns: (limit = 20) => request<ImportRun[]>(`/api/apple/import/runs?limit=${limit}`),

  getImportRun: (id: number) => request<ImportRun>(`/api/apple/import/runs/${id}`),

  uploadExportZip(file: File) {
    const form = new FormData()
    form.append('file', file)
    // 让浏览器自动生成带 boundary 的 multipart Content-Type。
    return mutate<ImportRun>('/api/apple/import/export-zip', { body: form })
  },
}

/** 常用 HK 指标的中文显示名与单位。 */
export const METRIC_META: Record<string, { label: string; unit: string; digits?: number }> = {
  HKQuantityTypeIdentifierStepCount: { label: '步数', unit: '步' },
  HKQuantityTypeIdentifierActiveEnergyBurned: { label: '活动消耗', unit: 'kcal' },
  HKQuantityTypeIdentifierBasalEnergyBurned: { label: '基础消耗', unit: 'kcal' },
  HKQuantityTypeIdentifierDistanceWalkingRunning: { label: '步行+跑步距离', unit: 'km', digits: 2 },
  HKQuantityTypeIdentifierAppleExerciseTime: { label: '锻炼时长', unit: '分钟' },
  HKQuantityTypeIdentifierAppleStandTime: { label: '站立时长', unit: '分钟' },
  HKQuantityTypeIdentifierFlightsClimbed: { label: '爬楼层数', unit: '层' },
  HKQuantityTypeIdentifierHeartRate: { label: '心率', unit: 'BPM' },
  HKQuantityTypeIdentifierRestingHeartRate: { label: '静息心率', unit: 'BPM' },
  HKQuantityTypeIdentifierWalkingHeartRateAverage: { label: '步行平均心率', unit: 'BPM' },
  HKQuantityTypeIdentifierHeartRateVariabilitySDNN: { label: '心率变异性(SDNN)', unit: 'ms' },
  HKQuantityTypeIdentifierVO2Max: { label: '最大摄氧量', unit: 'ml/kg·min', digits: 1 },
  HKQuantityTypeIdentifierRespiratoryRate: { label: '呼吸频率', unit: '次/分' },
  HKQuantityTypeIdentifierBodyMass: { label: '体重', unit: 'kg', digits: 1 },
  HKQuantityTypeIdentifierBodyMassIndex: { label: '身体质量指数', unit: '', digits: 1 },
  HKQuantityTypeIdentifierBodyFatPercentage: { label: '体脂率', unit: '%' },
  HKQuantityTypeIdentifierLeanBodyMass: { label: '去脂体重', unit: 'kg', digits: 1 },
  HKQuantityTypeIdentifierEnvironmentalAudioExposure: { label: '环境音量', unit: 'dB' },
  HKQuantityTypeIdentifierWalkingSpeed: { label: '步速', unit: 'm/s', digits: 2 },
  HKQuantityTypeIdentifierWalkingStepLength: { label: '步长', unit: 'cm', digits: 1 },
  HKQuantityTypeIdentifierWalkingDoubleSupportPercentage: {
    label: '双支撑相比',
    unit: '%',
    digits: 1,
  },
  HKQuantityTypeIdentifierAppleWalkingSteadiness: { label: '步行稳定性', unit: '%', digits: 1 },
}

export const WORKOUT_LABELS: Record<string, string> = {
  HKWorkoutActivityTypeWalking: '步行',
  HKWorkoutActivityTypeRunning: '跑步',
  HKWorkoutActivityTypeCycling: '骑行',
  HKWorkoutActivityTypeStairs: '爬楼',
  HKWorkoutActivityTypeStairClimbing: '踏步机',
  HKWorkoutActivityTypeTraditionalStrengthTraining: '传统力量训练',
  HKWorkoutActivityTypeFunctionalStrengthTraining: '功能性训练',
  HKWorkoutActivityTypeCoreTraining: '核心训练',
  HKWorkoutActivityTypeElliptical: '椭圆机',
  HKWorkoutActivityTypeHiking: '徒步',
  HKWorkoutActivityTypeSwimming: '游泳',
  HKWorkoutActivityTypeJumpRope: '跳绳',
  HKWorkoutActivityTypeBoxing: '拳击',
  HKWorkoutActivityTypeCrossTraining: '综合训练',
  HKWorkoutActivityTypeDownhillSkiing: '滑雪',
}

export function workoutLabel(type: string) {
  return WORKOUT_LABELS[type] ?? type.replace(/^HKWorkoutActivityType/, '')
}

export const SLEEP_STAGE_LABELS: Record<string, string> = {
  asleepCore: '核心睡眠',
  asleepDeep: '深度睡眠',
  asleepREM: 'REM 睡眠',
  asleepUnspecified: '睡眠',
  awake: '清醒',
  inBed: '在床',
}
