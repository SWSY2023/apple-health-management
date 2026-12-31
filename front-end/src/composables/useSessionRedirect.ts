import { useRouter } from 'vue-router'
import { useAuthStore } from '@/stores/auth'

export function useSessionRedirect() {
  const auth = useAuthStore()
  const router = useRouter()

  async function redirectToLogin() {
    auth.expire()
    await router.replace({
      path: '/login',
      query: { redirect: router.currentRoute.value.fullPath },
    })
  }

  return redirectToLogin
}
