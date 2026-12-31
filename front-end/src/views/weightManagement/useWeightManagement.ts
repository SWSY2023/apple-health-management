import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ApiError, getRequestErrorMessage } from '@/api/client'
import { healthApi, type BodyComposition } from '@/api/health'
import { useSessionRedirect } from '@/composables/useSessionRedirect'
import { formatMeasurement } from '@/lib/format'
import { exportBodyComposition } from './exportBodyComposition'

const metricConfigs = [
  { label: '体重', unit: 'kg', field: 'bodyWeight', color: 'var(--metric-weight)', icon: 'weight' },
  {
    label: '体脂率',
    unit: '%',
    field: 'bodyFatPercentage',
    color: 'var(--metric-fat)',
    icon: 'droplet',
  },
  {
    label: '去脂体重',
    unit: 'kg',
    field: 'leanBodyMass',
    color: 'var(--metric-lean)',
    icon: 'muscle',
  },
] as const
const metricItems = metricConfigs.map(({ field, label, icon }) => ({ value: field, label, icon }))
type MetricField = (typeof metricConfigs)[number]['field']
const periods = [
  { label: '7 天', value: 7 },
  { label: '30 天', value: 30 },
  { label: '90 天', value: 90 },
  { label: '全部', value: 0 },
] as const
const periodItems = periods.map((period) => ({ ...period }))

export function useWeightManagement() {
  const redirectToLogin = useSessionRedirect()
  const loading = ref(true)
  const dataError = ref('')
  const records = ref<BodyComposition[]>([])
  let loadVersion = 0
  let disposed = false

  const activeMetric = ref<MetricField>('bodyWeight')
  const activeConfig = computed(() =>
    metricConfigs.find((item) => item.field === activeMetric.value)!,
  )
  const activePeriod = ref<number>(30)
  const tableLimit = ref(10)
  const latestDate = computed(() => records.value.at(-1)?.date ?? '')
  const periodStart = computed(() => {
    if (!latestDate.value || activePeriod.value === 0) return ''
    const date = new Date(`${latestDate.value.slice(0, 10)}T00:00:00Z`)
    date.setUTCDate(date.getUTCDate() - activePeriod.value + 1)
    return date.toISOString().slice(0, 10)
  })
  const periodRecords = computed(() =>
    records.value.filter((record) => !periodStart.value || record.date >= periodStart.value),
  )
  const metricRecords = computed(() =>
    periodRecords.value.filter((record) => {
      const value = record[activeMetric.value]
      return value !== null && Number.isFinite(value)
    }),
  )
  const metricValues = computed(() =>
    metricRecords.value.map((record) => record[activeMetric.value] as number),
  )
  const newestRecord = computed(() => metricRecords.value.at(-1))
  const newestValue = computed(() => newestRecord.value?.[activeMetric.value] ?? null)
  const averageValue = computed(() =>
    metricValues.value.length
      ? metricValues.value.reduce((sum, value) => sum + value, 0) / metricValues.value.length
      : null,
  )
  const changeValue = computed(() => {
    if (metricValues.value.length < 2) return null
    return metricValues.value.at(-1)! - metricValues.value[0]!
  })
  const rangeValue = computed(() => {
    if (!metricValues.value.length) return '—'
    return `${formatMeasurement(Math.min(...metricValues.value))}–${formatMeasurement(Math.max(...metricValues.value))}`
  })
  const descendingRecords = computed(() => [...periodRecords.value].reverse())
  const visibleRecords = computed(() => descendingRecords.value.slice(0, tableLimit.value))
  const selectedPeriodLabel = computed(
    () => periods.find((period) => period.value === activePeriod.value)?.label ?? '全部',
  )

  function selectMetric(value: string | number) {
    const metric = metricConfigs.find((item) => item.field === value)
    if (metric) activeMetric.value = metric.field
  }
  function selectPeriod(value: string | number) {
    const period = periods.find((item) => item.value === value)
    if (!period) return
    activePeriod.value = period.value
    tableLimit.value = 10
  }
  async function loadData() {
    const version = ++loadVersion
    loading.value = true
    dataError.value = ''
    try {
      const body = await healthApi.getBodyComposition()
      if (disposed || version !== loadVersion) return
      records.value = [...body].sort((a, b) => a.date.localeCompare(b.date))
    } catch (error) {
      if (disposed || version !== loadVersion) return
      if (error instanceof ApiError && error.status === 401) {
        await redirectToLogin()
        return
      }
      dataError.value = getRequestErrorMessage(error)
    } finally {
      if (!disposed && version === loadVersion) loading.value = false
    }
  }

  function exportRecords() {
    exportBodyComposition(
      periodRecords.value,
      periodStart.value || records.value[0]?.date || '',
      latestDate.value,
    )
  }

  onMounted(() => void loadData())
  onBeforeUnmount(() => {
    disposed = true
    loadVersion += 1
  })

  return {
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
  }
}
