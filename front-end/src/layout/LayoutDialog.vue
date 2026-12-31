<script setup lang="ts">
import AppIcon from '@/components/AppIcon.vue'
import { useLayoutDialog } from './useLayoutDialog'

defineProps<{ headingId: string; title: string; closeLabel: string; pending?: boolean }>()
const emit = defineEmits<{ closed: [] }>()
const { dialog, closing, open, close, closeOnBackdrop, onClosed } = useLayoutDialog(() =>
  emit('closed'),
)
defineExpose({ open, close })
</script>

<template>
  <dialog
    ref="dialog"
    class="preferences-dialog surface"
    :class="{ 'is-closing': closing }"
    :aria-labelledby="headingId"
    @click="!pending && closeOnBackdrop($event)"
    @cancel.prevent="close"
    @close="onClosed"
  >
    <div class="sheet-handle" aria-hidden="true"><span /></div>
    <div class="preferences-content">
      <div class="dialog-heading">
        <div>
          <h2 :id="headingId">{{ title }}</h2>
        </div>
        <button
          class="icon-button"
          type="button"
          :aria-label="closeLabel"
          autofocus
          :disabled="pending"
          @click="close"
        >
          <AppIcon name="close" />
        </button>
      </div>
      <slot />
    </div>
  </dialog>
</template>

<style scoped src="./LayoutDialog.css"></style>
