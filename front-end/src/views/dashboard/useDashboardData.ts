import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { appleApi, type AppleSummary } from '@/api/apple'
import { ApiError, getRequestErrorMessage } from '@/api/client'
import { healthApi, type BodyComposition } from '@/api/health'
import { useSessionRedirect } from '@/composables/useSessionRedirect'
import { fetchActivityCards, type ActivityCard } from './activityCards'

export function useDashboardData() {
  const redirectToLogin = useSessionRedirect()
  const loading = ref(false)
  const recordsError = ref('')
  const syncError = ref('')
  const records = ref<BodyComposition[]>([])
  const datasetSummary = ref<AppleSummary | null>(null)
  const activityCards = ref<ActivityCard[]>([])
  let disposed = false
  let loadVersion = 0

  const sortedRecords = computed(() =>
    [...records.value].sort((a, b) => b.date.localeCompare(a.date)),
  )
  const latest = computed(() => sortedRecords.value[0] ?? null)
  const previous = computed(() => sortedRecords.value[1] ?? null)
  const recentRecords = computed(() => sortedRecords.value.slice(0, 6))
  const trendRecords = computed(() => sortedRecords.value.slice(0, 30))

  async function loadData() {
    if (loading.value) return
    loading.value = true
    recordsError.value = ''
    syncError.value = ''
    const version = ++loadVersion
    const [bodyResult, statusResult] = await Promise.allSettled([
      healthApi.getBodyComposition(),
      appleApi.getSummary(),
    ])
    if (disposed) return
    const sessionExpired = [bodyResult, statusResult].some(
      (result) =>
        result.status === 'rejected' &&
        result.reason instanceof ApiError &&
        result.reason.status === 401,
    )
    if (sessionExpired) {
      loading.value = false
      await redirectToLogin()
      return
    }
    if (bodyResult.status === 'fulfilled') records.value = bodyResult.value
    else recordsError.value = getRequestErrorMessage(bodyResult.reason)
    if (statusResult.status === 'fulfilled') datasetSummary.value = statusResult.value
    else syncError.value = getRequestErrorMessage(statusResult.reason)
    void fetchActivityCards().then((cards) => {
      if (!disposed && version === loadVersion && cards) activityCards.value = cards
    })
    loading.value = false
  }

  onMounted(() => void loadData())
  onBeforeUnmount(() => {
    disposed = true
  })

  return {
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
  }
}
