import { nextTick, onBeforeUnmount, onMounted, shallowRef, type Ref } from 'vue'
import { init, type EChartsCoreOption, type EChartsType } from 'echarts/core'

export function useCanvasChart(
  element: Ref<HTMLDivElement | null>,
  makeOption: (element: HTMLDivElement, animate: boolean) => EChartsCoreOption | null,
  { observeBody = false } = {},
) {
  const chart = shallowRef<EChartsType | null>(null)
  let resizeObserver: ResizeObserver | undefined
  let themeObserver: MutationObserver | undefined
  let motionPreference: MediaQueryList | undefined
  let colorPreference: MediaQueryList | undefined
  let disposed = false

  async function renderChart() {
    await nextTick()
    const host = element.value
    if (disposed || !host) return
    const animate =
      !motionPreference?.matches && document.documentElement.dataset.themeTransition !== 'wave'
    const option = makeOption(host, animate)
    if (!option) return
    chart.value ??= init(host, undefined, { renderer: 'canvas' })
    chart.value.setOption(option, true)
    chart.value.resize()
  }

  onMounted(() => {
    motionPreference = window.matchMedia('(prefers-reduced-motion: reduce)')
    colorPreference = window.matchMedia('(prefers-color-scheme: dark)')
    motionPreference.addEventListener('change', renderChart)
    colorPreference.addEventListener('change', renderChart)

    resizeObserver = new ResizeObserver(() => chart.value?.resize())
    if (element.value) resizeObserver.observe(element.value)

    const attributes = { attributeFilter: ['class', 'style', 'data-theme'] }
    themeObserver = new MutationObserver(renderChart)
    themeObserver.observe(document.documentElement, attributes)
    if (observeBody) themeObserver.observe(document.body, attributes)
    void renderChart()
  })

  onBeforeUnmount(() => {
    disposed = true
    resizeObserver?.disconnect()
    themeObserver?.disconnect()
    motionPreference?.removeEventListener('change', renderChart)
    colorPreference?.removeEventListener('change', renderChart)
    chart.value?.dispose()
    chart.value = null
  })

  return { chart, renderChart }
}
