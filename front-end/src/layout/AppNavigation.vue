<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, ref, watch, type CSSProperties } from 'vue'
import { useRoute } from 'vue-router'
import AppIcon from '@/components/AppIcon.vue'

defineProps<{ mobile?: boolean }>()
defineEmits<{ preferences: [] }>()

const route = useRoute()
const navigation = ref<HTMLElement | null>(null)
const lensStyle = ref<CSSProperties>()
const moving = ref(false)
let observer: ResizeObserver | undefined
let motionTimer: ReturnType<typeof setTimeout> | undefined

const menuItems = [
  { path: '/dashboard', title: '健康总览', shortTitle: '总览', icon: 'grid' },
  { path: '/weight', title: '身体趋势', shortTitle: '身体', icon: 'trend' },
  { path: '/activity', title: '运动活动', shortTitle: '运动', icon: 'footsteps' },
  { path: '/sleep', title: '睡眠', shortTitle: '睡眠', icon: 'moon-stars' },
  { path: '/insights', title: '健康统计', shortTitle: '统计', icon: 'chart' },
  { path: '/fatloss', title: '减脂管理', shortTitle: '减脂', icon: 'flame' },
  { path: '/sync', title: '数据同步', shortTitle: '同步', icon: 'apple' },
]

function updateLens() {
  const container = navigation.value
  const selected = container?.querySelector<HTMLElement>('a[aria-current="page"]')
  if (!container?.offsetWidth || !selected) return
  lensStyle.value = {
    width: `${selected.offsetWidth}px`,
    height: `${selected.offsetHeight}px`,
    transform: `translate3d(${selected.offsetLeft}px, ${selected.offsetTop}px, 0)`,
    opacity: 1,
  }
}

watch(
  () => route.path,
  async () => {
    moving.value = false
    clearTimeout(motionTimer)
    await nextTick()
    if (!navigation.value) return
    updateLens()
    moving.value = true
    motionTimer = setTimeout(() => (moving.value = false), 620)
  },
)

onMounted(() => {
  updateLens()
  observer = new ResizeObserver(updateLens)
  if (navigation.value) observer.observe(navigation.value)
})

onBeforeUnmount(() => {
  observer?.disconnect()
  clearTimeout(motionTimer)
})
</script>

<template>
  <nav
    ref="navigation"
    :class="mobile ? 'mobile-nav glass' : 'desktop-nav'"
    :aria-label="mobile ? '移动端导航' : undefined"
    :style="mobile ? { '--mobile-nav-columns': menuItems.length + 1 } : undefined"
  >
    <span
      v-show="lensStyle"
      class="nav-lens liquid-lens"
      :class="{ 'is-travelling': moving }"
      :style="lensStyle"
      aria-hidden="true"
    />
    <RouterLink
      v-for="item in menuItems"
      :key="item.path"
      :to="item.path"
      :class="{ 'nav-item': !mobile, 'is-active': route.path === item.path }"
      :aria-current="route.path === item.path ? 'page' : undefined"
      :aria-label="mobile ? item.title : undefined"
    >
      <AppIcon :name="item.icon" :size="mobile ? 19 : 20" />
      <span>{{ mobile ? item.shortTitle : item.title }}</span>
      <span v-if="!mobile && route.path === item.path" class="active-dot" />
    </RouterLink>
    <button v-if="mobile" type="button" aria-label="打开设置" @click="$emit('preferences')">
      <AppIcon name="settings" :size="19" /><span>设置</span>
    </button>
  </nav>
</template>

<style scoped src="./AppNavigation.css"></style>
