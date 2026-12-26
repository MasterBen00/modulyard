<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { webModules } from '../../core/modules'
import PageHeader from '../../core/ui/PageHeader.vue'
import { reportsQuery, savedQuery } from './reports'

const { data, error } = useQuery(reportsQuery)
const saved = useQuery(savedQuery)
const groups = computed(() => webModules.map((m) => ({ title: m.title, icon: m.icon, reports: (data.value ?? []).filter((r) => r.key.startsWith(`${m.key}.`)) })).filter((g) => g.reports.length))
</script>

<template>
  <PageHeader title="Reports" note="Every figure opens to where it comes from."><UButton icon="i-lucide-plus" to="/reports/build">Build a report</UButton></PageHeader>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-72 w-full rounded-xl" />
  <UEmpty v-else-if="!groups.length" icon="i-lucide-chart-column" title="No reports yet" description="Your role does not include any reports, or no module here has one." class="max-w-3xl" />
  <section v-if="saved.data.value?.length" class="mb-8" aria-label="Built here">
    <h2 class="mb-3 flex items-center gap-2 font-semibold"><UIcon name="i-lucide-hammer" class="size-4 text-quiet" />Built here</h2>
    <ul class="grid gap-3 sm:grid-cols-2 xl:grid-cols-3">
      <li v-for="r in saved.data.value" :key="r.id">
        <RouterLink :to="`/reports/own/${r.id}`" class="panel block h-full p-4 transition-colors hover:border-brand/50"><span class="font-medium">{{ r.name }}</span><span class="mt-1 block text-sm text-quiet">{{ r.about ? `${r.about} ` : '' }}{{ r.mine ? (r.shared ? 'Yours, shared.' : 'Only you see it.') : `Shared by ${r.owner}.` }}</span></RouterLink>
      </li>
    </ul>
  </section>
  <section v-for="g in groups" :key="g.title" class="mb-8" :aria-label="g.title">
    <h2 class="mb-3 flex items-center gap-2 font-semibold"><UIcon :name="g.icon" class="size-4 text-quiet" />{{ g.title }}</h2>
    <ul class="grid gap-3 sm:grid-cols-2 xl:grid-cols-3">
      <li v-for="r in g.reports" :key="r.key">
        <RouterLink :to="`/reports/${r.key}`" class="panel block h-full p-4 transition-colors hover:border-brand/50"><span class="font-medium">{{ r.title }}</span><span class="mt-1 block text-sm text-quiet">{{ r.about }}</span></RouterLink>
      </li>
    </ul>
  </section>
</template>
