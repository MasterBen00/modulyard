<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatMoment, today } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'

interface Paper { id: string; round: number; name: string; text: string; documentId: string | null; dueOn: string; confirmedAt: string | null }
const { data, error } = useQuery({ queryKey: ['documents', 'policies'], queryFn: () => get<Paper[]>('/api/documents/policies') })
const cache = useQueryClient()
const waiting = computed(() => data.value?.filter((p) => !p.confirmedAt) ?? [])
const done = computed(() => data.value?.filter((p) => p.confirmedAt) ?? [])
const busy = ref('')
const key = (p: Paper) => `${p.id} ${p.round}`
async function confirm(p: Paper) {
  busy.value = key(p)
  await attempt(() => post(`/api/documents/policies/${p.id}/confirm`, { round: p.round }), `You confirmed ${p.name}`)
  busy.value = ''
  await cache.invalidateQueries({ queryKey: ['documents', 'policies'] })
}
</script>

<template>
  <PageHeader title="Policies to read" />
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-72 rounded-xl" aria-label="Loading" />
  <div v-else class="grid max-w-3xl gap-6 text-sm">
    <p v-if="!waiting.length" class="panel p-5">You have read everything.</p>
    <article v-for="p in waiting" :key="key(p)" class="panel p-5" :aria-label="p.name">
      <h2 class="text-base font-semibold">{{ p.name }}</h2>
      <p :class="p.dueOn < today() ? 'text-bad' : 'text-muted'">Read this until {{ formatDate(p.dueOn) }}</p>
      <p class="my-4 leading-relaxed break-words whitespace-pre-line">{{ p.text }}</p>
      <div class="flex flex-wrap items-center gap-3">
        <UButton icon="i-lucide-check" :loading="busy === key(p)" @click="confirm(p)">I read and understood this</UButton>
        <UButton v-if="p.documentId" :to="`/r/documents.document/${p.documentId}`" color="neutral" variant="outline">Full document</UButton>
      </div>
    </article>
    <section v-if="done.length" class="panel p-5" aria-label="What you confirmed">
      <h2 class="mb-2 text-base font-semibold">What you confirmed</h2>
      <details v-for="p in done" :key="key(p)" class="border-t border-line py-2">
        <summary class="cursor-pointer">{{ p.name }}, version {{ p.round }} <span class="text-muted">{{ formatMoment(p.confirmedAt) }}</span></summary>
        <p class="mt-2 leading-relaxed break-words whitespace-pre-line">{{ p.text }}</p>
      </details>
    </section>
  </div>
</template>
