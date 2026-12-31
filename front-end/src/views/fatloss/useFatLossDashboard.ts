import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { getRequestErrorMessage } from '@/api/client'
import {
  fatlossApi,
  type Analysis,
  type DailyLedger,
  type FatLossDashboard,
  type FatLossOverview,
} from '@/api/fatloss'

const RANGE_OPTIONS = [
  { days: 30, label: '近30天' },
  { days: 90, label: '近90天' },
  { days: 180, label: '近半年' },
  { days: 'all', label: '全部' },
] as const
type RangeSelection = (typeof RANGE_OPTIONS)[number]['days']
const rangeItems = RANGE_OPTIONS.map(({ days, label }) => ({ value: days, label }))

export function useFatLossDashboard() {
  const rangeDays = ref<RangeSelection>(30)
  const loading = ref(false)
  const hasDashboardData = ref(false)
  const error = ref('')
  const overview = ref<FatLossOverview | null>(null)
  const ledgers = ref<DailyLedger[]>([])
  const analysis = ref<Analysis | null>(null)
  let disposed = false
  let rangeRequestId = 0
  let rangeController: AbortController | null = null
  let rangeDebounce: ReturnType<typeof setTimeout> | null = null
  const rangeCache = new Map<RangeSelection, FatLossDashboard>()

  const selectedRangeLabel = computed(
    () => RANGE_OPTIONS.find((option) => option.days === rangeDays.value)?.label ?? '所选区间',
  )

  async function loadData() {
    const requestedRange = rangeDays.value
    const requestId = ++rangeRequestId
    rangeController?.abort()
    const controller = new AbortController()
    rangeController = controller
    loading.value = true
    error.value = ''
    try {
      const result = await fatlossApi.getDashboard(requestedRange, { signal: controller.signal })
      if (disposed || requestId !== rangeRequestId) return
      rangeCache.set(requestedRange, result)
      applyDashboard(result)
    } catch (cause) {
      if (disposed || requestId !== rangeRequestId || isAbortError(cause)) return
      error.value = getRequestErrorMessage(cause)
    } finally {
      if (requestId === rangeRequestId) {
        loading.value = false
        rangeController = null
      }
    }
  }

  function setRange(value: string | number) {
    const nextRange = RANGE_OPTIONS.find((option) => String(option.days) === String(value))?.days
    if (nextRange == null || nextRange === rangeDays.value) return
    rangeDays.value = nextRange
    rangeRequestId += 1
    rangeController?.abort()
    rangeController = null
    if (rangeDebounce) clearTimeout(rangeDebounce)
    error.value = ''

    const cached = rangeCache.get(nextRange)
    if (cached) {
      applyDashboard(cached)
      loading.value = false
      return
    }

    loading.value = true
    rangeDebounce = setTimeout(() => {
      rangeDebounce = null
      void loadData()
    }, 120)
  }

  function applyDashboard(result: FatLossDashboard) {
    overview.value = result.overview
    ledgers.value = result.daily.days
    analysis.value = result.analysis
    hasDashboardData.value = true
  }

  function isAbortError(cause: unknown) {
    return cause instanceof Error && cause.name === 'AbortError'
  }

  onMounted(() => void loadData())
  onBeforeUnmount(() => {
    disposed = true
    rangeController?.abort()
    if (rangeDebounce) clearTimeout(rangeDebounce)
  })

  return {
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
  }
}
