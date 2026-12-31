import { createLensMap } from './glassOptics'

const surfaceSelector = '.glass, .glass-button, .icon-button, .liquid-lens'
const interactiveSelector = 'button:not(:disabled), a.nav-item, .mobile-nav > a'
const svgNamespace = 'http://www.w3.org/2000/svg'

/** Refraction samples the live compositor backdrop. No DOM copies or health-data screenshots. */
export function installLiquidGlass(root: HTMLElement) {
  const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)')
  const reducedTransparency = window.matchMedia('(prefers-reduced-transparency: reduce)')
  const highContrast = window.matchMedia('(prefers-contrast: more)')
  // WebKit/Gecko accept the syntax but do not reliably implement backdrop SVG displacement.
  const opticalBackdrop = /Chrome|Chromium|Edg\//.test(navigator.userAgent)
  document.documentElement.dataset.glassOptics = opticalBackdrop ? 'refractive' : 'specular'
  const definitions = document.createElementNS(svgNamespace, 'svg')
  definitions.setAttribute('width', '0')
  definitions.setAttribute('height', '0')
  definitions.setAttribute('aria-hidden', 'true')
  definitions.classList.add('liquid-filter-definitions')
  const defs = document.createElementNS(svgNamespace, 'defs')
  definitions.append(defs)
  document.body.append(definitions)
  const filters = new Map<string, { id: string; filter: SVGFilterElement; users: number }>()
  const surfaces = new Map<HTMLElement, string>()
  const observed = new Set<HTMLElement>()
  const animations = new Map<HTMLElement, Animation>()
  const pending = new Set<HTMLElement>()
  let frame = 0
  let counter = 0
  let pressing: HTMLElement | null = null

  function transparencyReduced() {
    return (
      document.documentElement.dataset.reduceTransparency === 'true' ||
      reducedTransparency.matches ||
      highContrast.matches
    )
  }
  function releaseFilter(element: HTMLElement) {
    const key = surfaces.get(element)
    if (!key) return
    const entry = filters.get(key)
    if (entry && --entry.users === 0) {
      entry.filter.remove()
      filters.delete(key)
    }
    surfaces.delete(element)
    element.style.removeProperty('--liquid-filter')
  }
  function buildFilter(element: HTMLElement) {
    if (!element.isConnected || !opticalBackdrop || transparencyReduced()) return
    const width = element.clientWidth
    const height = element.clientHeight
    if (!width || !height) return // A closed dialog / hidden mobile navigation has no optical surface yet.
    const computed = getComputedStyle(element)
    const radiusText = computed.borderTopLeftRadius
    const radius = Math.min(
      width / 2,
      height / 2,
      radiusText.includes('%')
        ? (Math.min(width, height) * parseFloat(radiusText)) / 100
        : parseFloat(radiusText) || 20,
    )
    const key = `${width}:${height}:${Math.round(radius)}`
    if (surfaces.get(element) === key) return
    releaseFilter(element)
    let entry = filters.get(key)
    if (!entry) {
      const map = createLensMap(width, height, radius)
      const canvas = document.createElement('canvas')
      canvas.width = map.width
      canvas.height = map.height
      const context = canvas.getContext('2d')
      if (!context) return
      const bitmap = context.createImageData(map.width, map.height)
      bitmap.data.set(map.pixels)
      context.putImageData(bitmap, 0, 0)
      const filter = document.createElementNS(svgNamespace, 'filter')
      const id = `health-glass-${++counter}`
      filter.id = id
      filter.setAttribute('x', '0')
      filter.setAttribute('y', '0')
      filter.setAttribute('filterUnits', 'userSpaceOnUse')
      filter.setAttribute('primitiveUnits', 'userSpaceOnUse')
      filter.setAttribute('width', String(width))
      filter.setAttribute('height', String(height))
      filter.setAttribute('color-interpolation-filters', 'sRGB')
      const image = document.createElementNS(svgNamespace, 'feImage')
      image.setAttribute('href', canvas.toDataURL())
      image.setAttribute('x', '0')
      image.setAttribute('y', '0')
      image.setAttribute('width', String(width))
      image.setAttribute('height', String(height))
      image.setAttribute('preserveAspectRatio', 'none')
      image.setAttribute('result', 'lens-map')
      const displacement = document.createElementNS(svgNamespace, 'feDisplacementMap')
      displacement.setAttribute('in', 'SourceGraphic')
      displacement.setAttribute('in2', 'lens-map')
      displacement.setAttribute('scale', String(map.scale))
      displacement.setAttribute('xChannelSelector', 'R')
      displacement.setAttribute('yChannelSelector', 'G')
      filter.append(image, displacement)
      defs.append(filter)
      entry = { id, filter, users: 0 }
      filters.set(key, entry)
    }
    entry.users++
    surfaces.set(element, key)
    element.style.setProperty('--liquid-filter', `url("#${entry.id}")`)
  }
  function flush() {
    frame = 0
    for (const element of pending) buildFilter(element)
    pending.clear()
    for (const element of observed)
      if (!element.isConnected) {
        releaseFilter(element)
        resizeObserver.unobserve(element)
        observed.delete(element)
        element.classList.remove('liquid-surface')
      }
  }
  function schedule(element: HTMLElement) {
    pending.add(element)
    if (!frame) frame = requestAnimationFrame(flush)
  }
  const resizeObserver = new ResizeObserver((entries) => {
    for (const entry of entries) if (entry.target instanceof HTMLElement) schedule(entry.target)
  })
  function attach(element: HTMLElement) {
    if (!observed.has(element)) {
      observed.add(element)
      resizeObserver.observe(element)
    }
    // Vue may replace a bound class list during a state change. Restore the optical class.
    if (!element.classList.contains('liquid-surface')) element.classList.add('liquid-surface')
    schedule(element)
  }
  function scan(node: Element) {
    if (node instanceof HTMLElement && node.matches(surfaceSelector)) attach(node)
    node.querySelectorAll<HTMLElement>(surfaceSelector).forEach(attach)
  }
  const observer = new MutationObserver((mutations) => {
    for (const mutation of mutations) {
      if (mutation.type === 'childList') {
        for (const node of mutation.addedNodes) if (node instanceof Element) scan(node)
      } else if (
        mutation.target instanceof HTMLElement &&
        mutation.target.matches(surfaceSelector)
      ) {
        attach(mutation.target)
      }
    }
    if (!frame) frame = requestAnimationFrame(flush)
  })
  observer.observe(root, {
    subtree: true,
    childList: true,
    attributes: true,
    attributeFilter: ['class', 'open'],
  })
  const preferenceObserver = new MutationObserver(updatePreferences)
  preferenceObserver.observe(document.documentElement, {
    attributes: true,
    attributeFilter: ['data-reduce-transparency'],
  })
  function updatePreferences() {
    if (transparencyReduced()) for (const element of surfaces.keys()) releaseFilter(element)
    else scan(root)
    if (reducedMotion.matches) {
      for (const animation of animations.values()) animation.cancel()
      animations.clear()
      pressing = null
    }
  }
  function interactive(target: EventTarget | null) {
    if (!(target instanceof Element)) return null
    return target.closest<HTMLElement>(interactiveSelector)
  }
  function press(target: HTMLElement | null) {
    if (!target || reducedMotion.matches) return
    if (pressing && pressing !== target) release()
    pressing = target
    animations.get(target)?.cancel()
    const animation = target.animate([{ scale: '1 1' }, { scale: '.96 .92' }], {
      duration: 130,
      easing: 'cubic-bezier(.2,.7,.3,1)',
      fill: 'forwards',
    })
    animations.set(target, animation)
  }
  function release() {
    const target = pressing
    pressing = null
    if (!target) return
    animations.get(target)?.cancel()
    if (reducedMotion.matches) return
    const animation = target.animate(
      [
        { scale: '.96 .92', offset: 0 },
        { scale: '1.045 1.065', offset: 0.38 },
        { scale: '.99 .985', offset: 0.65 },
        { scale: '1.007 1.008', offset: 0.84 },
        { scale: '1 1', offset: 1 },
      ],
      { duration: 540, easing: 'ease-out' },
    )
    animations.set(target, animation)
    animation.onfinish = () => {
      if (animations.get(target) === animation) animations.delete(target)
    }
  }
  const pointerDown = (event: PointerEvent) => {
    press(interactive(event.target))
  }
  const keyDown = (event: KeyboardEvent) => {
    if (!event.repeat && ['Enter', ' '].includes(event.key)) press(interactive(event.target))
  }
  const keyUp = (event: KeyboardEvent) => {
    if (['Enter', ' '].includes(event.key)) release()
  }
  root.addEventListener('pointerdown', pointerDown, { passive: true })
  root.addEventListener('keydown', keyDown)
  window.addEventListener('pointerup', release)
  window.addEventListener('pointercancel', release)
  window.addEventListener('blur', release)
  window.addEventListener('keyup', keyUp)
  for (const query of [reducedMotion, reducedTransparency, highContrast])
    query.addEventListener('change', updatePreferences)
  scan(root)

  return () => {
    observer.disconnect()
    preferenceObserver.disconnect()
    resizeObserver.disconnect()
    cancelAnimationFrame(frame)
    for (const element of observed) {
      element.classList.remove('liquid-surface')
      element.style.removeProperty('--liquid-filter')
    }
    observed.clear()
    definitions.remove()
    for (const animation of animations.values()) animation.cancel()
    root.removeEventListener('pointerdown', pointerDown)
    root.removeEventListener('keydown', keyDown)
    window.removeEventListener('pointerup', release)
    window.removeEventListener('pointercancel', release)
    window.removeEventListener('blur', release)
    window.removeEventListener('keyup', keyUp)
    for (const query of [reducedMotion, reducedTransparency, highContrast])
      query.removeEventListener('change', updatePreferences)
  }
}
