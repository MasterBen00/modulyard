<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import PageHeader from '../../core/ui/PageHeader.vue'
import { countOf, type Watched } from './watches'

const { data, error, isFetching, refetch } = useQuery({ queryKey: ['list', 'health'], queryFn: () => get<Watched[]>('/api/health-check') })
const wrong = computed(() => data.value?.filter((w) => w.count || w.failed) ?? [])
const fine = computed(() => data.value?.filter((w) => !w.count && !w.failed) ?? [])
const whole = ref<string[]>([])
</script>

<template>
  <PageHeader title="Health check" note="Finds mistakes in the records: things that are missing, entered twice or do not agree."><UButton color="neutral" variant="outline" icon="i-lucide-refresh-cw" :loading="isFetching" @click="refetch()">Check again</UButton></PageHeader>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-72 w-full max-w-4xl rounded-xl" />
  <UEmpty v-else-if="!data.length" icon="i-lucide-stethoscope" title="Nothing to check for you" description="Your role does not include any of these checks." class="max-w-3xl" />
  <div v-else class="max-w-4xl space-y-6">
    <p class="panel flex items-center gap-3 px-4 py-3 text-sm"><UIcon :name="wrong.length ? 'i-lucide-circle-alert' : 'i-lucide-circle-check'" class="size-5 shrink-0" :class="wrong.length ? 'text-warning' : 'text-success'" />{{ wrong.length ? `${wrong.length} of ${data.length} checks found something.` : `All ${data.length} checks are fine.` }}</p>
    <section v-for="w in wrong" :key="w.key" class="panel p-5" :aria-label="w.title">
      <h2 class="flex items-center gap-2 font-semibold">{{ w.title }}<UBadge v-if="!w.failed" color="neutral" variant="outline" class="rounded-full bg-panel tabular-nums">{{ countOf(w) }}</UBadge></h2>
      <p class="mt-1 text-sm text-quiet">{{ w.failed ? 'This could not be checked now. Try again later.' : w.why }}</p>
      <ul class="mt-3 max-h-72 divide-y divide-line overflow-y-auto text-sm"><li v-for="(f, i) in whole.includes(w.key) ? w.findings : w.findings.slice(0, 20)" :key="i"><RouterLink :to="f.link" class="flex items-center gap-2 py-2 hover:text-brand"><span class="min-w-0 flex-1 break-words">{{ f.text }}</span><UIcon name="i-lucide-chevron-right" class="size-4 shrink-0 text-quiet" /></RouterLink></li></ul>
      <UButton v-if="w.findings.length > 20 && !whole.includes(w.key)" class="mt-3" size="sm" color="neutral" variant="outline" icon="i-lucide-chevrons-down" @click="whole.push(w.key)">Show all {{ w.findings.length }}</UButton>
    </section>
    <section v-if="fine.length" aria-label="Checks that are fine"><h2 class="mb-3 font-semibold">Fine</h2><ul class="panel divide-y divide-line text-sm"><li v-for="w in fine" :key="w.key" class="flex items-center gap-3 px-4 py-2.5"><UIcon name="i-lucide-check" class="size-4 shrink-0 text-success" />{{ w.title }}: none</li></ul></section>
  </div>
</template>
