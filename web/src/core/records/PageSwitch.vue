<script setup lang="ts">
import { computed } from 'vue'
import { formatNumber } from '../format'

const props = defineProps<{ total: number; size: number }>()
const page = defineModel<number>({ required: true })
const last = computed(() => Math.max(Math.ceil(props.total / props.size) - 1, 0))
</script>

<template>
  <div class="mt-4 flex items-center justify-between gap-3 text-sm text-quiet">
    <span>Showing {{ formatNumber(page * size + 1) }} to {{ formatNumber(Math.min((page + 1) * size, total)) }} of {{ formatNumber(total) }}</span>
    <UFieldGroup v-if="last > 0">
      <UButton color="neutral" variant="outline" icon="i-lucide-chevrons-left" aria-label="First page" :disabled="page === 0" @click="page = 0" />
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-left" aria-label="Previous page" :disabled="page === 0" @click="page--" />
      <UButton color="neutral" variant="outline" class="min-w-12 justify-center tabular-nums" aria-current="page">{{ formatNumber(page + 1) }}</UButton>
      <UButton color="neutral" variant="outline" icon="i-lucide-chevron-right" aria-label="Next page" :disabled="page >= last" @click="page++" />
      <UButton color="neutral" variant="outline" icon="i-lucide-chevrons-right" aria-label="Last page" :disabled="page >= last" @click="page = last" />
    </UFieldGroup>
  </div>
</template>
