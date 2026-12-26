<script setup lang="ts">
import { PRESETS } from './reports'

/** Ready periods, or days of your own. */
export interface Days { preset: string; from: string | null; to: string | null }
const model = defineModel<Days>({ required: true })
defineProps<{ id?: string }>()
const set = (change: Partial<Days>) => (model.value = { ...model.value, ...change })
</script>

<template>
  <div class="flex flex-wrap items-center gap-2">
    <select :id="id" class="input w-auto" aria-label="Period" :value="model.preset" @change="set({ preset: ($event.target as HTMLSelectElement).value })"><option v-for="[key, title] in PRESETS" :key="key" :value="key">{{ title }}</option><option value="CUSTOM">Choose days</option></select>
    <template v-if="model.preset === 'CUSTOM'">
      <input type="date" class="input w-auto" aria-label="First day" :value="model.from ?? ''" @change="set({ from: ($event.target as HTMLInputElement).value || null })" />
      <input type="date" class="input w-auto" aria-label="Last day" :value="model.to ?? ''" @change="set({ to: ($event.target as HTMLInputElement).value || null })" />
    </template>
  </div>
</template>
