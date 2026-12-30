<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { useForm } from '../../core/ui/form'
import ShiftCard from './ShiftCard.vue'
import { STATES, when, type Shift } from './kit'

/** The own page of a volunteer: choosing times, and what they did. */
interface Page { company: string; zone: string; name: string; state: string; hours: string | null; shifts: Shift[]; times: { id: string; name: string; startsAt: string; place: string | null; state: string; hours: string | null }[] }
const route = useRoute()
const path = `/api/open/charity/${route.params.company as string}/volunteer/${route.params.key as string}`
const { data: p, error, refetch } = useQuery({ queryKey: ['open-volunteer', path], retry: false, queryFn: async () => { const x = await get<Page>(path); document.title = `Your times, ${x.company}`; return x } })
const mine = computed(() => (p.value?.shifts ?? []).filter((s) => s.mine))
const free = computed(() => (p.value?.shifts ?? []).filter((s) => !s.mine))
const past = computed(() => (p.value?.times ?? []).filter((t) => ['CAME', 'MISSED'].includes(t.state)))
const form = useForm()
const at = ref('')
async function change(what: 'join' | 'leave', id: string) { at.value = id; await form.submit(() => post(`${path}/${what}/${id}`)); await refetch() }
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-3xl space-y-6 px-4 py-8 text-sm sm:py-12">
    <div v-if="error && !p" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">We cannot find this page</h1><p class="mt-2 text-quiet">Open the link in our mail again.</p></div>
    <USkeleton v-else-if="!p" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header><p class="text-quiet">{{ p.company }}</p><h1 class="text-2xl font-semibold tracking-tight">Hello {{ p.name }}</h1><p v-if="Number(p.hours)" class="mt-1 text-base">You helped {{ Number(p.hours) }} hours so far. Thank you!</p></header>
      <p v-if="p.state !== 'ACTIVE'" class="panel p-5 text-base">Thank you for offering your help. We get in touch with you first. After that, you choose your times here.</p>
      <template v-else>
        <p v-if="form.problem.value" role="alert" class="rounded-md bg-error/10 p-3 text-bad">{{ form.problem.value }}</p>
        <section aria-label="You come here"><h2 class="mb-3 text-lg font-semibold">You come here</h2><p v-if="!mine.length" class="text-quiet">Nothing chosen yet.</p><ul v-else class="space-y-3"><ShiftCard v-for="s in mine" :key="s.id" :shift="s" :zone="p.zone"><UButton color="neutral" variant="outline" :loading="form.busy.value && at === s.id" @click="change('leave', s.id)">I cannot come</UButton></ShiftCard></ul></section>
        <section v-if="free.length" aria-label="Help is needed here"><h2 class="mb-3 text-lg font-semibold">Help is needed here</h2><ul class="space-y-3"><ShiftCard v-for="s in free" :key="s.id" :shift="s" :zone="p.zone"><UButton v-if="!s.refused" :loading="form.busy.value && at === s.id" @click="change('join', s.id)">I come</UButton><p v-else class="text-quiet sm:max-w-48 sm:text-right">{{ s.refused }}</p></ShiftCard></ul></section>
      </template>
      <section v-if="past.length" class="panel p-5" aria-label="You were here"><h2 class="text-lg font-semibold">You were here</h2><ul class="mt-2 divide-y divide-line"><li v-for="t in past" :key="t.id" class="flex justify-between gap-4 py-2"><span class="min-w-0 break-words">{{ t.name }}<span class="block text-quiet">{{ when(t.startsAt, t.startsAt, p.zone).split(',')[0] }}</span></span><span class="shrink-0">{{ Number(t.hours) ? `${Number(t.hours)} hours` : STATES[t.state] }}</span></li></ul></section>
    </template>
  </main>
</template>
