<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import AppIcon from '@/components/AppIcon.vue'

type Value = string | number
const props = defineProps<{
  modelValue: Value
  items: { value: Value; label: string; icon?: string }[]
  label: string
}>()
const emit = defineEmits<{ 'update:modelValue': [value: Value] }>()
const container = ref<HTMLDivElement | null>(null)
const lens = ref<HTMLSpanElement | null>(null)
const buttons = new Map<Value, HTMLButtonElement>()
const ready = ref(false)
const selectedIndex = computed(() =>
  props.items.findIndex((item) => item.value === props.modelValue),
)
let observer: ResizeObserver | null = null
let stretch: Animation | undefined
let disposed = false
const motionPreference = window.matchMedia('(prefers-reduced-motion: reduce)')
function updateMotionPreference() {
  if (motionPreference.matches) stretch?.cancel()
}
function setButton(value: Value, element: unknown) {
  if (element instanceof HTMLButtonElement) buttons.set(value, element)
  else buttons.delete(value)
}
async function measure(animate = false) {
  await nextTick()
  if (disposed || !container.value || !lens.value) return
  const selected = buttons.get(props.modelValue)
  if (!selected) {
    ready.value = false
    return
  }
  const current = lens.value
  const previous = Number(current.dataset.left ?? selected.offsetLeft)
  current.style.width = `${selected.offsetWidth}px`
  current.style.height = `${selected.offsetHeight}px`
  current.style.translate = `${selected.offsetLeft}px ${selected.offsetTop}px`
  current.dataset.left = String(selected.offsetLeft)
  ready.value = true
  if (animate && !motionPreference.matches) {
    stretch?.cancel()
    const travel = Math.min(
      0.3,
      (Math.abs(selected.offsetLeft - previous) / Math.max(selected.offsetWidth, 1)) * 0.12,
    )
    stretch = current.animate(
      [
        { scale: '1 1' },
        { scale: `${1 + travel} .86`, offset: 0.3 },
        { scale: '.96 1.06', offset: 0.66 },
        { scale: '1 1' },
      ],
      { duration: 570, easing: 'cubic-bezier(.2,.75,.3,1)' },
    )
  }
}
function navigate(event: KeyboardEvent, index: number) {
  let next = index
  if (event.key === 'ArrowRight' || event.key === 'ArrowDown')
    next = (index + 1) % props.items.length
  else if (event.key === 'ArrowLeft' || event.key === 'ArrowUp')
    next = (index - 1 + props.items.length) % props.items.length
  else if (event.key === 'Home') next = 0
  else if (event.key === 'End') next = props.items.length - 1
  else return
  event.preventDefault()
  const item = props.items[next]
  if (item) {
    emit('update:modelValue', item.value)
    buttons.get(item.value)?.focus()
  }
}
watch(
  () => props.modelValue,
  () => void measure(true),
)
watch(
  () => props.items,
  () => void measure(),
  { deep: true },
)
onMounted(() => {
  motionPreference.addEventListener('change', updateMotionPreference)
  observer = new ResizeObserver(() => void measure())
  if (container.value) observer.observe(container.value)
  void measure()
  void document.fonts.ready.then(() => {
    if (!disposed) void measure()
  })
})
onBeforeUnmount(() => {
  disposed = true
  motionPreference.removeEventListener('change', updateMotionPreference)
  observer?.disconnect()
  stretch?.cancel()
})
</script>

<template>
  <div ref="container" class="liquid-segment" role="radiogroup" :aria-label="label">
    <span
      ref="lens"
      class="segment-lens liquid-lens"
      :class="{ 'is-ready': ready }"
      aria-hidden="true"
    />
    <button
      v-for="(item, index) in items"
      :key="item.value"
      :ref="(element) => setButton(item.value, element)"
      type="button"
      role="radio"
      :aria-checked="modelValue === item.value"
      :class="{ selected: modelValue === item.value }"
      :tabindex="index === selectedIndex || (selectedIndex === -1 && index === 0) ? 0 : -1"
      @click="emit('update:modelValue', item.value)"
      @keydown="navigate($event, index)"
    >
      <AppIcon v-if="item.icon" :name="item.icon" :size="17" />{{ item.label }}
    </button>
  </div>
</template>

<style scoped src="./LiquidSegment.css"></style>
