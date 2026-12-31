import { appleApi } from '@/api/apple'
import { isoDaysAgo } from '@/lib/dates'
import { formatNumber } from '@/lib/format'

export interface ActivityCard {
  key: string
  label: string
  icon: string
  value: string
  link: string
  linkLabel: string
}

function sleepText(minutes: number | null | undefined) {
  if (minutes == null || !Number.isFinite(minutes) || minutes <= 0) return '—'
  const hours = Math.floor(minutes / 60)
  const mins = Math.round(minutes % 60)
  return hours ? `${hours}h${mins ? `${mins}m` : ''}` : `${mins}m`
}

export async function fetchActivityCards(): Promise<ActivityCard[] | null> {
  // 单次请求同时取近14天活动指标与静息心率（远程库场景减少往返）。
  const [dailyResult, sleepResult] = await Promise.allSettled([
    appleApi.getDaily(
      [
        'HKQuantityTypeIdentifierStepCount',
        'HKQuantityTypeIdentifierActiveEnergyBurned',
        'HKQuantityTypeIdentifierAppleExerciseTime',
        'HKQuantityTypeIdentifierRestingHeartRate',
      ],
      isoDaysAgo(13),
    ),
    appleApi.getSleep(isoDaysAgo(2)),
  ])
  if (dailyResult.status === 'rejected') return null
  const activityFrom = isoDaysAgo(6)
  const activityRows = dailyResult.value.filter(
    (row) => row.type !== 'HKQuantityTypeIdentifierRestingHeartRate' && row.date >= activityFrom,
  )
  const dailyTotals = new Map<string, number>()
  for (const row of activityRows) {
    if (row.sum == null) continue
    dailyTotals.set(row.type, (dailyTotals.get(row.type) ?? 0) + row.sum)
  }
  const days = new Set(activityRows.map((row) => row.date)).size || 1
  const nights =
    sleepResult.status === 'fulfilled'
      ? sleepResult.value.filter((night) => night.asleepMinutes > 0)
      : []
  const lastNight = nights.length ? (nights.at(-1) ?? null) : null
  const restingRows = dailyResult.value.filter(
    (row) => row.type === 'HKQuantityTypeIdentifierRestingHeartRate',
  )
  const resting = restingRows.length ? (restingRows.at(-1)?.avg ?? null) : null
  return [
    {
      key: 'steps',
      label: '近7天日均步数',
      icon: 'footsteps',
      value: `${formatNumber((dailyTotals.get('HKQuantityTypeIdentifierStepCount') ?? 0) / days)} 步`,
      link: '/activity',
      linkLabel: '运动活动',
    },
    {
      key: 'energy',
      label: '近7天日均活动消耗',
      icon: 'flame',
      value: `${formatNumber((dailyTotals.get('HKQuantityTypeIdentifierActiveEnergyBurned') ?? 0) / days)} kcal`,
      link: '/activity',
      linkLabel: '运动活动',
    },
    {
      key: 'sleep',
      label: '昨晚睡眠',
      icon: 'moon-stars',
      value: sleepText(lastNight?.asleepMinutes),
      link: '/sleep',
      linkLabel: '睡眠详情',
    },
    {
      key: 'resting',
      label: '最新静息心率',
      icon: 'heart-pulse',
      value: resting == null ? '—' : `${formatNumber(resting, 0)} BPM`,
      link: '/insights',
      linkLabel: '健康统计',
    },
  ]
}
