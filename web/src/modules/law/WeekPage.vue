<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'
import { get } from '../../core/api'
import { formatDate, today } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'
import { shift, STATES, type DateEntry } from './office'

const route = useRoute()
const chosen = ref(typeof route.query.day === 'string' ? route.query.day : today())
const { data, error } = useQuery({
  queryKey: computed(() => ['law', 'week', chosen.value]),
  queryFn: () => get<{ from: string; to: string; dates: DateEntry[] }>(`/api/law/week?day=${encodeURIComponent(chosen.value || today())}`),
  retry: false,
})
const days = computed(() => {
  const week = data.value
  return week ? Array.from({ length: 7 }, (_, i) => shift(week.from, i)).map((date) => ({ date, entries: week.dates.filter((entry) => entry.dueOn === date) })) : []
})
</script>
<template>
  <div class="min-w-0">
    <PageHeader title="Court week">
      <div class="flex flex-wrap gap-2">
        <UButton color="neutral" variant="outline" @click="chosen = shift(chosen || today(), -7)">Previous week</UButton>
        <UButton color="neutral" variant="outline" @click="chosen = today()">This week</UButton>
        <UButton color="neutral" variant="outline" @click="chosen = shift(chosen || today(), 7)">Next week</UButton>
      </div>
    </PageHeader>
    <label class="mb-4 block text-sm">Jump to date<input v-model="chosen" type="date" class="input mt-1 block w-full max-w-xs"></label>
    <p v-if="error" class="text-bad" role="alert">{{ error.message }}</p>
    <p v-else-if="!data" class="text-quiet" role="status">Loading dates</p>
    <div v-else class="grid min-w-0 grid-cols-1 items-start gap-3 md:grid-cols-2 2xl:grid-cols-3">
      <section v-for="d in days" :key="d.date" class="panel min-w-0 space-y-2 p-4" :aria-label="formatDate(d.date)">
        <h2 class="font-semibold">{{ formatDate(d.date) }}</h2>
        <p v-if="!d.entries.length" class="text-sm text-quiet">No dates</p>
        <ul v-else class="divide-y divide-line"><li v-for="entry in d.entries" :key="entry.id" class="space-y-1 py-2 text-sm">
          <p class="font-medium wrap-anywhere">{{ entry.name }}</p>
          <RouterLink class="link wrap-anywhere" :to="`/r/law.matter/${entry.matterId}`">{{ entry.matterNumber }} · {{ entry.matter }}</RouterLink>
          <p class="text-quiet wrap-anywhere">{{ [entry.kind === 'HEARING' ? 'Hearing' : 'Deadline', entry.atTime?.slice(0, 5), entry.court, entry.place, entry.people].filter(Boolean).join(' · ') }}</p>
          <p v-if="entry.state !== 'OPEN'" class="text-success">{{ STATES[entry.state] }}</p><p v-else-if="entry.critical && !entry.confirmedAt" class="text-warning">Needs confirmation</p>
        </li></ul>
      </section>
    </div>
  </div>
</template>
