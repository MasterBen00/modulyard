<script setup lang="ts">
/** Narrows a long page down while somebody types. */
defineProps<{ label: string }>()
const model = defineModel<string>({ required: true })
</script>

<template>
  <label class="mb-6 flex min-h-10 max-w-md items-center gap-2.5 rounded-lg border border-line bg-panel px-3.5 text-quiet shadow-xs">
    <UIcon name="i-lucide-search" class="size-4 shrink-0" /><input v-model="model" type="search" class="w-full min-w-0 bg-transparent text-sm text-ink outline-none placeholder:text-dimmed" :placeholder="label" :aria-label="label" />
  </label>
</template>
