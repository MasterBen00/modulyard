<script setup lang="ts">
import { onMounted, useTemplateRef } from 'vue'

defineProps<{ title: string }>()
defineEmits<{ close: [] }>()
const close = useTemplateRef<HTMLElement>('head')
// So the keyboard goes on inside the pane that was just opened.
onMounted(() => close.value?.querySelector('button')?.focus({ preventScroll: true }))
</script>

<template>
  <div ref="head" class="flex h-14 shrink-0 items-center gap-2 border-b border-line px-3">
    <UButton color="neutral" variant="ghost" icon="i-lucide-x" :aria-label="`Close ${title.toLowerCase()}`" @click="$emit('close')" />
    <h2 class="min-w-0 flex-1 truncate text-sm font-semibold">{{ title }}</h2><slot />
  </div>
</template>
