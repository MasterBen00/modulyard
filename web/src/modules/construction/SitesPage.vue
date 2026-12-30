<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { get } from '../../core/api'
import { formatDate, today } from '../../core/format'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import { many, type SiteCard } from './kit'

/** All places where we build now, with what waits at each. */
const { data: sites, error } = useQuery({ queryKey: ['construction', 'sites'], queryFn: () => get<SiteCard[]>('/api/construction/sites') })
const facts = (s: SiteCard) => [
  { n: s.defects, late: s.lateDefects, text: many(s.defects, 'open defect') }, { n: s.questions, late: s.lateQuestions, text: many(s.questions, 'question') },
  { n: s.variations, late: 0, text: many(s.variations, 'variation') + ' to agree' }, { n: s.sheets, late: 0, text: many(s.sheets, 'day sheet') + ' to approve' },
].filter((f) => f.n)
</script>

<template>
  <PageHeader title="Building sites" :note="sites?.length ? many(sites.length, 'active site') : undefined"><UButton v-if="can('construction.estimate.create')" color="neutral" variant="outline" icon="i-lucide-calculator" to="/r/construction.estimate/new">New estimate</UButton></PageHeader>
  <p v-if="error && !sites" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!sites" class="h-64 rounded-xl" aria-label="Loading" />
  <section v-else-if="!sites.length" class="panel max-w-2xl p-6 text-sm"><h2 class="text-base font-semibold">No site yet</h2><p class="mt-1 text-quiet">A site begins when a client says yes to an estimate and you start the project. An active project with work items, a drawing, a defect or a day sheet shows up here too.</p></section>
  <ul v-else class="grid grid-cols-1 gap-4 text-sm md:grid-cols-2 xl:grid-cols-3"><li v-for="s in sites" :key="s.id"><RouterLink :to="`/construction/site/${s.id}`" class="panel flex h-full flex-col gap-3 p-5 hover:border-brand">
    <span><span class="block text-base font-semibold">{{ s.name }}</span><span class="block text-quiet">{{ [s.client, s.address].filter(Boolean).join(', ') }}</span></span>
    <span v-if="s.endsOn" :class="s.endsOn < today() ? 'text-bad' : 'text-quiet'">{{ s.endsOn < today() ? 'Should have been ready' : 'Ready' }} {{ formatDate(s.endsOn) }}</span>
    <span v-if="facts(s).length" class="flex flex-wrap gap-2"><span v-for="f in facts(s)" :key="f.text" class="rounded-full px-2.5 py-1 text-xs" :class="f.late ? 'bg-error/10 text-bad' : 'bg-canvas'">{{ f.text }}{{ f.late ? `, ${f.late} late` : '' }}</span></span>
    <span class="mt-auto flex items-center gap-1.5 text-xs" :class="s.today ? 'text-success' : 'text-quiet'"><UIcon :name="s.today ? 'i-lucide-check' : 'i-lucide-notebook-pen'" class="size-4" />{{ s.today ? 'Today is written down' : 'No day sheet for today yet' }}</span>
  </RouterLink></li></ul>
</template>
