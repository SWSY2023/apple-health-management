<script setup lang="ts">
import { useAuthStore } from '@/stores/auth'

defineProps<{ initial: string; account?: boolean }>()
defineEmits<{ openAccount: [] }>()

const auth = useAuthStore()
</script>

<template>
  <div :class="account ? 'account-profile' : 'preferences-profile'">
    <span v-if="account" class="profile-avatar" aria-hidden="true">{{ initial }}</span>
    <button
      v-else
      class="profile-avatar"
      type="button"
      aria-label="查看账户信息与修改密码"
      title="查看账户信息与修改密码"
      @click="$emit('openAccount')"
    >
      {{ initial }}
    </button>
    <strong>{{ auth.username || '我的账户' }}</strong>
    <span>{{ account ? '个人健康账户 · 数据仅自己可见' : '个人健康账户' }}</span>
  </div>
</template>

<style scoped src="./DialogProfile.css"></style>
