<script setup lang="ts">
import { computed } from 'vue'
import { show, type Field, type Values } from './types'

/** A value as lists show it. */
const props = defineProps<{ field: Field; value: unknown; label?: string; record?: Values }>()
const text = computed(() => show(props.field, props.value, props.label, props.record))
</script>

<template>
  <span v-if="field.kind === 'TAGS'" class="flex gap-1"><UBadge v-for="tag in (value as string[] | null)" :key="tag" color="neutral" variant="outline" class="rounded-full bg-panel">{{ tag }}</UBadge></span>
  <UBadge v-else-if="field.kind === 'CHOICE' && text" color="neutral" variant="outline" class="rounded-full bg-panel">{{ text }}</UBadge>
  <span v-else-if="field.kind === 'YES_NO'"><UIcon v-if="value" name="i-lucide-check" class="size-4 align-middle text-brand" /><span class="sr-only">{{ text }}</span></span>
  <a v-else-if="field.kind === 'FILE' && value" class="link" :href="`/api/files/${value}?preview=true`" target="_blank" rel="noopener" @click.stop>Open file</a>
  <template v-else>{{ text }}</template>
</template>
