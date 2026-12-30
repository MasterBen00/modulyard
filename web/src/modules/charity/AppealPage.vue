<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { formatMoney } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import GiveForm from './GiveForm.vue'
import GoalBar from './GoalBar.vue'
import { amountOf, day, many, type Giving } from './kit'

/** One appeal: what it is for, how far it is, who gave, and giving. Also the page of somebody who collects for it. */
interface Collector { id: string; name: string; person: string; story: string | null; raised: string; goal: string | null }
interface Appeal {
  company: string; currency: string; id: string; name: string; state: string; text: string | null; about: string | null; picture: boolean; raised: string; matched: string; matchedBy: string | null; matchPercent: string | null; matching: boolean; goal: string | null; givers: number; endsOn: string | null
  news: { date: string; title: string; text: string | null }[]; last: { name: string | null; amount: string; message: string | null; inMemory: string | null; date: string }[]; pages: Collector[]; page: Collector | null; canCollect: boolean; giving: Giving
}
const route = useRoute()
const company = route.params.company as string
const id = route.params.appeal as string
const who = computed(() => (route.query.for ? String(route.query.for) : ''))
const path = `/api/open/charity/${company}/appeal/${id}`
const { data: a, error } = useQuery({ queryKey: computed(() => ['open-appeal', path, who.value]), retry: false, queryFn: async () => { const x = await get<Appeal>(`${path}${who.value ? `?for=${encodeURIComponent(who.value)}` : ''}`); document.title = `${x.page?.name ?? x.name}, ${x.company}`; return x } })
const money = (n: number | string) => formatMoney(n, a.value!.currency)
const collecting = ref(false)
const sent = ref(false)
const v = ref({ title: '', person: '', email: '', goal: '', story: '', agreed: false, website: '' })
const form = useForm()
async function collect() {
  if (!(await form.submit(() => post(`${path}/collect`, { ...v.value, goal: v.value.goal.trim() ? (amountOf(v.value.goal) ?? -1) : null })))) return
  collecting.value = false
  sent.value = true
}
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-5xl px-4 py-6 text-sm sm:py-10">
    <div v-if="error && !a" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">We cannot find this appeal</h1><p class="mt-2 text-quiet">It may not be open yet.</p></div>
    <USkeleton v-else-if="!a" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <div v-else class="grid grid-cols-1 items-start gap-6 lg:grid-cols-[minmax(0,1fr)_24rem]">
      <div class="space-y-6">
        <header><p class="text-quiet"><RouterLink :to="`/give/${company}`" class="hover:underline">{{ a.company }}</RouterLink></p><h1 class="text-3xl font-semibold tracking-tight break-words">{{ a.page?.name ?? a.name }}</h1><p v-if="a.page" class="mt-1 text-base">{{ a.page.person }} collects for <RouterLink :to="`/give/${company}/${id}`" class="link">{{ a.name }}</RouterLink></p><p v-else-if="a.text" class="mt-2 max-w-prose text-base">{{ a.text }}</p></header>
        <img v-if="a.picture" :src="`${path}/picture`" alt="" class="max-h-96 w-full rounded-xl object-cover">
        <section class="space-y-2" aria-label="So far"><GoalBar big :raised="a.page?.raised ?? a.raised" :matched="a.page ? 0 : a.matched" :goal="a.page ? a.page.goal : a.goal" :currency="a.currency" /><p v-if="!a.page">From {{ many(a.givers, 'giver') }}{{ Number(a.matched) ? `. ${money(a.matched)} of it from ${a.matchedBy ?? 'a friend of ours'}` : '' }}{{ a.endsOn && a.state === 'OPEN' ? `. Until ${day(a.endsOn)}` : '' }}.</p><p v-if="a.matching && a.state === 'OPEN'" class="rounded-md bg-success/10 p-3 text-base">{{ a.matchedBy ?? 'A friend of ours' }} adds {{ Number(a.matchPercent) === 100 ? 'the same again' : `${Number(a.matchPercent)}%` }} to every gift.</p></section>
        <p v-if="a.page?.story" class="max-w-prose text-base leading-relaxed whitespace-pre-line">{{ a.page.story }}</p>
        <p v-if="a.about" class="max-w-prose text-base leading-relaxed whitespace-pre-line">{{ a.about }}</p>
        <section v-if="a.news.length && !a.page" aria-label="News"><h2 class="text-lg font-semibold">News</h2><ul class="mt-2 space-y-4"><li v-for="n in a.news" :key="n.date + n.title"><p class="text-quiet">{{ day(n.date) }}</p><h3 class="text-base font-medium">{{ n.title }}</h3><p v-if="n.text" class="max-w-prose whitespace-pre-line">{{ n.text }}</p></li></ul></section>
        <section v-if="a.pages.length && !a.page" aria-label="They collect for it"><h2 class="text-lg font-semibold">They collect for it</h2><ul class="mt-2 grid grid-cols-1 gap-3 sm:grid-cols-2"><li v-for="p in a.pages" :key="p.id"><RouterLink :to="{ path: `/give/${company}/${id}`, query: { for: p.id } }" class="panel block p-3 hover:border-brand"><b class="break-words">{{ p.name }}</b><span class="block text-quiet">{{ p.person }}</span><GoalBar class="mt-2" :raised="p.raised" :goal="p.goal" :currency="a.currency" /></RouterLink></li></ul></section>
        <template v-if="a.canCollect"><p v-if="sent" role="status" class="rounded-md bg-success/10 p-3">Thank you! We look at your page and send you its address.</p><p v-else><UButton color="neutral" variant="outline" icon="i-lucide-megaphone" @click="collecting = true">Collect for it yourself</UButton></p></template>
        <section v-if="a.last.length" aria-label="Last gifts"><h2 class="text-lg font-semibold">Last gifts</h2><ul class="mt-2 divide-y divide-line"><li v-for="(g, i) in a.last" :key="i" class="flex justify-between gap-4 py-2.5"><div class="min-w-0"><p class="font-medium break-words">{{ g.name ?? 'Somebody' }}</p><p v-if="g.inMemory" class="text-quiet">In memory of {{ g.inMemory }}</p><p v-if="g.message" class="break-words">{{ g.message }}</p></div><span class="shrink-0 tabular-nums">{{ money(g.amount) }}</span></li></ul></section>
      </div>
      <GiveForm v-if="a.state === 'OPEN'" :key="who" :company :name="a.company" :currency="a.currency" :giving="a.giving" :appeal="id" :page="a.page?.id" :person="a.page?.person" />
      <div v-else class="panel p-5"><p class="text-base font-medium">This appeal is over. Thank you to everybody who gave.</p><p class="mt-2"><RouterLink :to="`/give/${company}`" class="link">See what we collect for now</RouterLink></p></div>
    </div>
    <ModalDialog v-if="collecting && a" title="Collect for it yourself" @close="collecting = false"><form class="space-y-4 text-sm" novalidate @submit.prevent="collect"><p>Run, bake or have a birthday, and ask your friends to give. You get a page of your own, and all gifts go straight to {{ a.company }}.</p><TextField v-model="v.title" label="Title of your page" required maxlength="200" :error="form.fields.value.title" /><FormField v-slot="x" label="Why you do it" :error="form.fields.value.story"><textarea :id="x.id" v-model="v.story" class="input min-h-24" maxlength="4000" /></FormField><TextField v-model="v.goal" label="Your goal" inputmode="decimal" :error="form.fields.value.goal ?? form.fields.value.amount" /><TextField v-model="v.person" label="Your name" required maxlength="200" autocomplete="name" :error="form.fields.value.name" /><TextField v-model="v.email" type="email" label="Email" required maxlength="200" autocomplete="email" :error="form.fields.value.email" /><input v-model="v.website" class="hidden" tabindex="-1" autocomplete="off" aria-hidden="true">
      <div><label class="flex items-start gap-2"><input v-model="v.agreed" type="checkbox" class="mt-0.5"><span>{{ a.company }} may keep these details and show my name on the page.</span></label><p v-if="form.fields.value.agreed" class="mt-1 text-bad">{{ form.fields.value.agreed }}</p></div><p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">Send it</UButton></div></form></ModalDialog>
  </main>
</template>
