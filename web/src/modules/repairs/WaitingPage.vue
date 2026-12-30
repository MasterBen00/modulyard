<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get, post } from '../../core/api'
import { formatMoney } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'
import { many, waits } from './kit'

/** Ready and not collected, and prices nobody answered. The oldest come first. */
interface Waiting { id: string; number: string; device: string; contact: string; phone: string | null; email: boolean; state: string; days: number; reminders: number; left: string; shelf: string | null }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['repairs', 'waiting'], queryFn: () => get<Waiting[]>('/api/repairs/waiting') })
const groups = computed(() => ([['READY', 'Ready to collect', 'Everything that is finished was collected.'], ['QUOTED', 'Waits for a yes or no', 'Every price has an answer.']] as const).map(([k, title, none]) => ({ k, title, none, rows: (data.value ?? []).filter((w) => w.state === k) })))
const remind = (w: Waiting) => attempt(async () => { await post(`/api/repairs/jobs/${w.id}/remind`); await Promise.all(['repairs', 'record', 'side'].map((k) => client.invalidateQueries({ queryKey: [k] }))) }, `${w.contact} gets an email`)
</script>

<template>
  <PageHeader title="Waiting for customers" note="Send a reminder with one click, or call them." />
  <p v-if="error && !data" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-64 w-full rounded-xl" aria-label="Loading" />
  <div v-else class="grid grid-cols-1 items-start gap-6 text-sm lg:grid-cols-2">
    <section v-for="g in groups" :key="g.k" class="panel p-4" :aria-label="g.title"><h2 class="font-semibold">{{ g.title }}</h2>
      <p v-if="!g.rows.length" class="mt-2 text-quiet">{{ g.none }}</p>
      <ul v-else class="mt-2 divide-y divide-line"><li v-for="w in g.rows" :key="w.id" class="flex flex-wrap items-start justify-between gap-3 py-3">
        <div class="min-w-0 flex-1 basis-52"><RouterLink :to="`/r/repairs.job/${w.id}`" class="link font-medium">{{ w.device }}</RouterLink><p>{{ w.contact }}</p>
          <p class="text-xs" :class="w.days >= 14 ? 'text-bad' : 'text-quiet'">{{ w.number }}{{ w.shelf ? `, ${w.shelf}` : '' }}, waits {{ waits(w.days) }}{{ w.reminders ? `, ${many(w.reminders, 'reminder')} sent` : '' }}</p><p v-if="Number(w.left) > 0" class="text-xs text-quiet">{{ formatMoney(w.left) }} to pay</p></div>
        <div class="flex gap-2"><UButton v-if="w.phone" size="sm" color="neutral" variant="outline" icon="i-lucide-phone" :to="`tel:${w.phone.replace(/[^+\d]/g, '')}`" external>{{ w.phone }}</UButton><UButton v-if="w.email" size="sm" color="neutral" variant="outline" icon="i-lucide-mail" @click="remind(w)">Remind</UButton></div>
      </li></ul>
    </section>
  </div>
</template>
