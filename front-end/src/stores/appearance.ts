import { computed, nextTick, ref, watch } from 'vue'
import { defineStore } from 'pinia'
import { canAnimateThemeWave, getThemeWaveGeometry } from '@/lib/themeTransition'

export type Theme = 'system' | 'light' | 'dark'

/** Only visual preferences are persisted. Account and health data stay out of storage. */
export const useAppearanceStore = defineStore('appearance', () => {
  const theme = ref<Theme>('system')
  const reduceTransparency = ref(false)
  const themeTransitionPending = ref(false)
  try {
    const saved = JSON.parse(localStorage.getItem('health-appearance') || '{}')
    if (['system', 'light', 'dark'].includes(saved.theme)) theme.value = saved.theme
    reduceTransparency.value = saved.reduceTransparency === true
  } catch {
    /* Storage can be unavailable in private browsing. */
  }

  const darkQuery = window.matchMedia('(prefers-color-scheme: dark)')
  const systemDark = ref(darkQuery.matches)
  darkQuery.addEventListener('change', (event) => {
    systemDark.value = event.matches
  })
  const isDark = computed(
    () => theme.value === 'dark' || (theme.value === 'system' && systemDark.value),
  )

  watch(
    [theme, reduceTransparency, isDark],
    () => {
      document.documentElement.dataset.theme = isDark.value ? 'dark' : 'light'
      document.documentElement.dataset.reduceTransparency = String(reduceTransparency.value)
      try {
        localStorage.setItem(
          'health-appearance',
          JSON.stringify({ theme: theme.value, reduceTransparency: reduceTransparency.value }),
        )
      } catch {
        /* Preferences still work for the current page. */
      }
    },
    { immediate: true, flush: 'sync' },
  )

  async function toggleTheme(origin: HTMLElement): Promise<void> {
    if (themeTransitionPending.value) return
    const target: Theme = isDark.value ? 'light' : 'dark'
    const applyTheme = () => {
      theme.value = target
    }
    const root = document.documentElement
    if (
      !canAnimateThemeWave(
        typeof document.startViewTransition === 'function',
        typeof root.animate === 'function',
        window.matchMedia('(prefers-reduced-motion: reduce)').matches,
      )
    ) {
      applyTheme()
      return
    }

    themeTransitionPending.value = true
    const { x, y, radius } = getThemeWaveGeometry(
      origin.getBoundingClientRect(),
      window.innerWidth,
      window.innerHeight,
    )
    let transition: ViewTransition | undefined
    let reveal: Animation | undefined
    let finished: Promise<void> | undefined
    root.dataset.themeTransition = 'wave'
    try {
      transition = document.startViewTransition(async () => {
        applyTheme()
        await nextTick()
        // Theme observers update chart canvases after Vue's DOM work. Two frames
        // let those paints complete before the browser captures the new page.
        await waitForPaint()
        await waitForPaint()
      })
      // A skipped transition may reject ready/finished independently.
      finished = transition.finished.catch(() => undefined)
      await transition.ready
      reveal = root.animate(
        [
          { clipPath: `circle(0px at ${x}px ${y}px)` },
          { clipPath: `circle(${radius}px at ${x}px ${y}px)` },
        ],
        {
          duration: 640,
          easing: 'cubic-bezier(0.22, 0.7, 0.18, 1)',
          fill: 'both',
          pseudoElement: '::view-transition-new(root)',
        },
      )
      await reveal.finished
      await finished
    } catch {
      // Hidden tabs, unsupported pseudo-element animation, or cancellation still
      // complete the requested switch and release the shortcut immediately.
      transition?.skipTransition()
      applyTheme()
      await finished
    } finally {
      reveal?.cancel()
      delete root.dataset.themeTransition
      themeTransitionPending.value = false
    }
  }

  return { theme, reduceTransparency, isDark, themeTransitionPending, toggleTheme }
})

function waitForPaint(): Promise<void> {
  return new Promise((resolve) => {
    // A background tab may pause requestAnimationFrame entirely.
    const timer = window.setTimeout(resolve, 80)
    window.requestAnimationFrame(() => {
      window.clearTimeout(timer)
      resolve()
    })
  })
}
