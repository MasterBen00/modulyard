<script setup lang="ts">
import { attempt } from '../../core/ui/toast'

const props = defineProps<{ address: string; label: string }>()
const copy = () => attempt(() => navigator.clipboard.writeText(props.address), 'Copied')
</script>

<template>
  <div class="flex gap-2"><input class="input min-w-0" readonly :value="address" :aria-label="label" @focus="($event.target as HTMLInputElement).select()" /><UButton color="neutral" variant="outline" icon="i-lucide-copy" @click="copy">Copy</UButton></div>
</template>
