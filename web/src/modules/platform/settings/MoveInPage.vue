<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../../core/api'
import PageHeader from '../../../core/ui/PageHeader.vue'

interface Step { type: string; title: string; about: string; to: string | null; from: { key: string; title: string; how: string }[] }
const { data } = useQuery({ queryKey: ['move-in'], queryFn: () => get<Step[]>('/api/move-in') })
const programs = [
  { key: 'SUITE', title: 'Another business suite', note: 'Its exported lists of products, contacts and stock' },
  { key: 'SHEET', title: 'Spreadsheets or something else', note: 'Any .csv or .xlsx file' },
]
const program = ref('SUITE')
const steps = computed(() => (data.value ?? []).map((s) => ({ ...s, from: s.from.filter((f) => f.key.startsWith(`${program.value}.`)) })))
</script>

<template>
  <PageHeader title="Move in" note="Bring what you have in other software. You see every file before anything is added, and each import can be undone." />
  <fieldset class="mb-6">
    <legend class="mb-2 text-sm font-medium">What do you use now?</legend>
    <div class="grid gap-3 sm:grid-cols-2">
      <label v-for="p in programs" :key="p.key" class="panel flex cursor-pointer items-start gap-3 p-4 text-sm" :class="program === p.key && 'ring-2 ring-brand'">
        <input v-model="program" type="radio" class="mt-0.5" name="program" :value="p.key" /><span><span class="font-medium">{{ p.title }}</span><span class="block text-quiet">{{ p.note }}</span></span>
      </label>
    </div>
  </fieldset>
  <ol class="space-y-4">
    <li v-for="(s, i) in steps" :key="s.title" class="panel p-5 sm:p-6">
      <h2 class="font-semibold">{{ i + 1 }}. {{ s.title }}</h2>
      <p class="mt-1 text-sm text-quiet">{{ s.about }}</p>
      <UButton v-if="s.to" class="mt-4" color="neutral" variant="outline" :to="s.to">Open</UButton>
      <template v-else-if="s.from.length">
        <div v-for="f in s.from" :key="f.key" class="mt-4 flex flex-col gap-3 border-t border-line pt-4 sm:flex-row sm:items-start sm:justify-between">
          <p class="max-w-3xl text-sm"><span v-if="s.from.length > 1" class="font-medium">{{ f.title }}. </span>{{ f.how }}</p>
          <UButton class="shrink-0 self-start" color="neutral" variant="outline" icon="i-lucide-upload" :to="`/import/${s.type}?from=${f.key}`">Bring in {{ f.title.toLowerCase() }}</UButton>
        </div>
      </template>
      <div v-else class="mt-4 flex flex-col gap-3 border-t border-line pt-4 sm:flex-row sm:items-start sm:justify-between">
        <p class="text-sm">Any file with a heading row will do. You choose where each column goes. There is an empty file with our headings too.</p>
        <UButton class="shrink-0 self-start" color="neutral" variant="outline" icon="i-lucide-upload" :to="`/import/${s.type}`">Bring in a file</UButton>
      </div>
    </li>
  </ol>
  <p class="mt-6 max-w-3xl text-sm text-quiet">Old orders and paid invoices are best kept in the old software to look at. Start here on the first day of a month, with what is still open. Every list can take a file: open it, then Import a file.</p>
</template>
