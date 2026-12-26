<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get } from '../../core/api'
import { formatDate } from '../../core/format'

/** What residents see: the costs of their building. */
interface Page { company: string; property: string; year: number; years: number[]; total: string; charged: string; costs: { number: string; name: string; building: string | null; from: string; to: string; amount: string; charged: string; divided: string }[] }
const path = `/api/open/property/${encodeURIComponent(useRoute().params.token as string)}`
const year = ref<number>()
const { data, error } = useQuery({ queryKey: computed(() => ['open', path, year.value]), queryFn: () => get<Page>(path + (year.value ? `?year=${year.value}` : '')), retry: false, placeholderData: (old) => old })
watch(data, (d) => { if (d) document.title = `Costs of ${d.property}` }, { immediate: true })
const robots = Object.assign(document.createElement('meta'), { name: 'robots', content: 'noindex, nofollow' })
onMounted(() => document.head.append(robots))
onBeforeUnmount(() => robots.remove())
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-2xl px-4 py-8 sm:py-14">
    <div v-if="error && !data" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This link does not work</h1><p class="mt-2 text-sm text-quiet">The page may be closed. Ask your building manager for a new link.</p></div>
    <USkeleton v-else-if="!data" class="h-80 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <p class="mb-1 text-sm text-quiet">{{ data.company }}</p>
      <h1 class="text-2xl font-semibold tracking-tight break-words">Costs of {{ data.property }}</h1>
      <nav v-if="data.years.length > 1" aria-label="Year" class="mt-4 flex flex-wrap gap-2">
        <UButton v-for="y in data.years" :key="y" size="sm" color="neutral" :variant="y === data.year ? 'solid' : 'outline'" :aria-pressed="y === data.year" @click="year = y">{{ y }}</UButton>
      </nav>
      <p v-if="!data.costs.length" class="panel mt-6 p-6 text-center text-sm text-quiet">No costs were shared yet.</p>
      <template v-else>
        <dl class="panel mt-6 grid gap-4 p-5 sm:grid-cols-2">
          <div><dt class="text-sm text-quiet">Costs in {{ data.year }}</dt><dd class="text-2xl font-semibold tabular-nums">{{ data.total }}</dd></div>
          <div><dt class="text-sm text-quiet">Charged to residents and owners</dt><dd class="text-2xl font-semibold tabular-nums">{{ data.charged }}</dd></div>
        </dl>
        <ul class="panel mt-4 divide-y divide-line text-sm">
          <li v-for="c in data.costs" :key="c.number" class="flex items-start justify-between gap-4 p-4">
            <div class="min-w-0"><h2 class="font-semibold break-words">{{ c.name }}</h2><p class="text-quiet">{{ formatDate(c.from) }} to {{ formatDate(c.to) }}<template v-if="c.building">, {{ c.building }}</template></p><p class="text-quiet">Divided by: {{ c.divided }}</p></div>
            <div class="shrink-0 text-right tabular-nums"><p class="font-semibold">{{ c.amount }}</p><p v-if="c.charged !== c.amount" class="text-quiet">{{ c.charged }} charged</p></div>
          </li>
        </ul>
        <p class="mt-4 text-sm text-quiet">Your own share is on your bill. Ask your building manager to see a receipt.</p>
      </template>
    </template>
  </main>
</template>
