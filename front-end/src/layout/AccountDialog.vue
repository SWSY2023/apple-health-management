<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import AppIcon from '@/components/AppIcon.vue'
import { ApiError } from '@/api/health'
import { useAuthStore } from '@/stores/auth'
import DialogProfile from './DialogProfile.vue'
import LayoutDialog from './LayoutDialog.vue'

defineProps<{ userInitial: string }>()

const router = useRouter()
const auth = useAuthStore()
const account = ref<InstanceType<typeof LayoutDialog> | null>(null)
const accountError = ref('')
const passwordPending = ref(false)
const fields = [
  {
    name: 'currentPassword',
    id: 'account-current-password',
    label: '当前密码',
    placeholder: '输入当前密码',
  },
  {
    name: 'newPassword',
    id: 'account-new-password',
    label: '新密码',
    placeholder: '至少 12 个字符',
  },
  {
    name: 'confirmPassword',
    id: 'account-confirm-password',
    label: '确认新密码',
    placeholder: '再次输入新密码',
  },
] as const
const passwords = reactive({ currentPassword: '', newPassword: '', confirmPassword: '' })
const visible = reactive({ currentPassword: false, newPassword: false, confirmPassword: false })

function resetForm() {
  for (const { name } of fields) {
    passwords[name] = ''
    visible[name] = false
  }
  accountError.value = ''
}

function validatePasswordChange(): string {
  if (!passwords.currentPassword) return '请输入当前密码。'
  if (passwords.newPassword.length < 12) return '新密码至少需要 12 个字符。'
  if (passwords.newPassword.length > 72) return '新密码最多支持 72 个字符。'
  if (passwords.newPassword === passwords.currentPassword) return '新密码需要与当前密码不同。'
  if (passwords.newPassword !== passwords.confirmPassword) return '两次输入的新密码不一致。'
  return ''
}

async function changePassword() {
  if (passwordPending.value) return
  accountError.value = validatePasswordChange()
  if (accountError.value) return
  passwordPending.value = true
  try {
    await auth.changePassword(passwords.currentPassword, passwords.newPassword)
    await account.value?.close()
    await router.replace({ path: '/login', query: { passwordChanged: '1' } })
  } catch (error) {
    if (error instanceof ApiError && error.status === 400) {
      accountError.value =
        '修改失败：当前密码不正确，或新密码不满足要求（至少 12 位且与当前密码不同）。'
    } else {
      accountError.value = error instanceof Error ? error.message : '暂时无法修改密码，请稍后重试。'
    }
  } finally {
    passwordPending.value = false
  }
}

defineExpose({ open: () => account.value?.open() })
</script>

<template>
  <LayoutDialog
    ref="account"
    class="account-dialog"
    heading-id="account-title"
    title="账户信息"
    close-label="关闭账户信息"
    :pending="passwordPending"
    @closed="resetForm"
  >
    <DialogProfile account :initial="userInitial" />
    <form class="account-form" :aria-busy="passwordPending" @submit.prevent="changePassword">
      <h3 class="account-section-heading">修改密码</h3>
      <div v-for="field in fields" :key="field.name" class="account-field">
        <label :for="field.id">{{ field.label }}</label>
        <div class="account-input">
          <AppIcon name="lock" :size="18" />
          <input
            :id="field.id"
            v-model="passwords[field.name]"
            :name="field.name"
            :type="visible[field.name] ? 'text' : 'password'"
            :autocomplete="field.name === 'currentPassword' ? 'current-password' : 'new-password'"
            :placeholder="field.placeholder"
            :minlength="field.name === 'newPassword' ? 12 : undefined"
            required
            :disabled="passwordPending"
          />
          <button
            class="account-eye"
            type="button"
            :aria-label="(visible[field.name] ? '隐藏' : '显示') + field.label"
            :aria-pressed="visible[field.name]"
            :disabled="passwordPending"
            @click="visible[field.name] = !visible[field.name]"
          >
            <AppIcon :name="visible[field.name] ? 'eye-off' : 'eye'" :size="18" />
          </button>
        </div>
      </div>
      <p v-if="accountError" class="account-error" role="alert">
        <AppIcon name="alert" :size="16" /><span>{{ accountError }}</span>
      </p>
      <p class="account-hint">
        <AppIcon name="info" :size="15" />
        <span
          >新密码至少 12
          个字符，且需与当前密码不同；修改成功后会自动退出，请使用新密码重新登录。</span
        >
      </p>
      <button
        class="primary-button account-submit"
        type="submit"
        :disabled="
          passwordPending ||
          !passwords.currentPassword ||
          !passwords.newPassword ||
          !passwords.confirmPassword
        "
      >
        <span v-if="passwordPending" class="account-spinner" aria-hidden="true"></span>
        <span>{{ passwordPending ? '正在提交…' : '更新密码' }}</span>
      </button>
    </form>
  </LayoutDialog>
</template>

<style scoped src="./AccountDialog.css"></style>
