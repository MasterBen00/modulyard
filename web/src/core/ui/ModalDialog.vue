<script setup lang="ts">
import { titleOnly } from './dialog'

defineProps<{ title: string; wide?: boolean }>()
const emit = defineEmits<{ close: [] }>()
// A click beside the dialog must not throw away what someone has typed.
const content = { ...titleOnly, onInteractOutside: (event: Event) => event.preventDefault() }
</script>

<template>
  <UModal open :title :content :ui="{ content: wide ? 'max-w-3xl' : 'max-w-md' }" @update:open="$event || emit('close')">
    <template #body><slot /></template>
  </UModal>
</template>
