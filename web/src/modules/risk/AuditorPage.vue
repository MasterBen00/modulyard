<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { watch } from 'vue'
import { useRoute } from 'vue-router'
import { get } from '../../core/api'

/** What an auditor from outside sees: chosen requirements with their proof, and nothing to change. */
interface Shown { name: string; source: string; state: string; note: string | null; reviewOn: string | null; files: { id: string; name: string; about: string; on: string; until: string | null }[] }
const base = `/api/open/auditor/${encodeURIComponent(useRoute().params.token as string)}`
const { data, error } = useQuery({ queryKey: ['auditor', base], queryFn: () => get<{ company: string; name: string; auditor: string; until: string; requirements: Shown[] }>(base), retry: false, refetchOnWindowFocus: false })
watch(data, (d) => { if (d) document.title = `${d.name}, ${d.company}` }, { immediate: true })
const SOURCES: Record<string, string> = { LAW: 'Law', BUYER: 'Buyer', STANDARD: 'Standard', COMPANY: 'Own rule' }
const STATES: Record<string, string> = { UNKNOWN: 'Not checked yet', MET: 'Met', PARTLY: 'Partly met', NOT_MET: 'Not met' }
const day = (d: string) => new Intl.DateTimeFormat('en-GB', { dateStyle: 'medium' }).format(new Date(`${d}T00:00:00`))
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-3xl space-y-6 px-4 py-8 sm:py-12">
    <div v-if="error" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This page is not open</h1><p class="mt-2 text-sm text-quiet">The time may be over. Ask the company for a new address.</p></div>
    <USkeleton v-else-if="!data" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header>
        <p class="text-sm text-quiet">{{ data.company }}</p>
        <h1 class="text-2xl font-semibold tracking-tight break-words">{{ data.name }}</h1>
        <p class="mt-2 text-sm text-quiet">For {{ data.auditor }}. Open until {{ day(data.until) }}. The company sees when you look and which files you take.</p>
      </header>
      <section v-for="(r, i) in data.requirements" :key="i" class="panel p-5" :aria-label="r.name">
        <div class="flex flex-wrap items-start justify-between gap-2">
          <h2 class="min-w-0 font-semibold break-words">{{ r.name }}</h2>
          <span class="rounded-full border border-line px-2.5 py-0.5 text-xs font-medium">{{ STATES[r.state] }}</span>
        </div>
        <p class="mt-1 text-sm text-quiet">{{ SOURCES[r.source] }}<template v-if="r.reviewOn">, looked at again on {{ day(r.reviewOn) }}</template></p>
        <p v-if="r.note" class="mt-2 text-sm whitespace-pre-line break-words">{{ r.note }}</p>
        <ul v-if="r.files.length" class="mt-3 divide-y divide-line border-t border-line text-sm">
          <li v-for="f in r.files" :key="f.id" class="flex flex-wrap justify-between gap-x-4 gap-y-1 py-2.5"><span class="min-w-0"><a :href="`${base}/files/${f.id}`" class="link break-all" download>{{ f.name }}</a><span class="block text-quiet">{{ f.about }}</span></span><span class="text-quiet">{{ day(f.on) }}<template v-if="f.until">, good until {{ day(f.until) }}</template></span></li>
        </ul>
        <p v-else class="mt-3 border-t border-line pt-3 text-sm text-quiet">No proof is here yet.</p>
      </section>
    </template>
  </main>
</template>
