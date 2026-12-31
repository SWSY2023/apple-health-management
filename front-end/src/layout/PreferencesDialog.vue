<script setup lang="ts">
import { ref } from 'vue'
import AppIcon from '@/components/AppIcon.vue'
import { useAppearanceStore, type Theme } from '@/stores/appearance'
import DialogProfile from './DialogProfile.vue'
import LayoutDialog from './LayoutDialog.vue'

defineProps<{ userInitial: string; logoutPending: boolean }>()
defineEmits<{ openAccount: []; logout: [] }>()

const appearance = useAppearanceStore()
const preferences = ref<InstanceType<typeof LayoutDialog> | null>(null)
const themes: { value: Theme; name: string; icon: string }[] = [
  { value: 'light', name: '浅色', icon: 'sun' },
  { value: 'dark', name: '深色', icon: 'moon' },
  { value: 'system', name: '跟随系统', icon: 'monitor' },
]

defineExpose({ open: () => preferences.value?.open() })
</script>

<template>
  <LayoutDialog
    ref="preferences"
    heading-id="preferences-title"
    title="外观与显示"
    close-label="关闭设置"
  >
    <DialogProfile :initial="userInitial" @open-account="$emit('openAccount')" />
    <fieldset class="theme-options">
      <legend>外观</legend>
      <div class="theme-grid">
        <button
          v-for="theme in themes"
          :key="theme.value"
          type="button"
          :aria-pressed="appearance.theme === theme.value"
          :class="{ selected: appearance.theme === theme.value }"
          @click="appearance.theme = theme.value"
        >
          <AppIcon :name="theme.icon" :size="24" /><span>{{ theme.name }}</span
          ><AppIcon
            v-if="appearance.theme === theme.value"
            class="theme-check"
            name="check"
            :size="14"
          />
        </button>
      </div>
    </fieldset>
    <h3 class="display-heading">显示与辅助功能</h3>
    <label class="transparency-option" for="reduce-transparency"
      ><span
        ><strong>关闭液态玻璃效果</strong><small>使用实色背景，让文字和控件更清晰。</small></span
      ><input
        id="reduce-transparency"
        v-model="appearance.reduceTransparency"
        type="checkbox"
        role="switch"
    /></label>
    <p class="accessibility-note">
      <AppIcon name="info" :size="16" />界面会同时尊重系统的减少动态效果与增强对比度设置。
    </p>
    <div class="mobile-account">
      <span><strong>退出登录</strong><small>退出当前个人健康账户</small></span>
      <button
        type="button"
        class="icon-button mobile-logout-button"
        :disabled="logoutPending"
        :aria-label="logoutPending ? '正在退出' : '退出登录'"
        :title="logoutPending ? '正在退出' : '退出登录'"
        @click="$emit('logout')"
      >
        <AppIcon
          :name="logoutPending ? 'refresh' : 'logout'"
          :size="19"
          :class="{ spin: logoutPending }"
        />
      </button>
    </div>
    <button class="primary-button dialog-done" type="button" @click="preferences?.close()">
      完成
    </button>
  </LayoutDialog>
</template>

<style scoped src="./PreferencesDialog.css"></style>
