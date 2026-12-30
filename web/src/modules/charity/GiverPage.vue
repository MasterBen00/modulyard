<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatMoney } from '../../core/format'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import PaperPrint from './PaperPrint.vue'
import { EVERY, amountOf, day, ofYear } from './kit'
import { usePrint } from './print'

/** The own page of a giver: regular gifts to change, and everything they gave. */
interface Mine { number: string; date: string; amount: string; kind: string; what: string | null; appeal: string | null; key: string }
interface Regular { id: string; amount: string; every: string; state: string; nextOn: string | null; payBy: string; appeal: string | null; trouble: string | null }
interface Giver { company: string; details: string | null; currency: string; name: string; address: string | null; gifts: Mine[]; promises: Regular[]; declared: boolean; taxText: string | null }
const route = useRoute()
const router = useRouter()
const company = route.params.company as string
const path = `/api/open/charity/${company}/giver/${route.params.key as string}`
const { data: g, error, refetch } = useQuery({ queryKey: ['open-giver', path], retry: false, queryFn: async () => { const x = await get<Giver>(path); document.title = `Your gifts, ${x.company}`; return x } })
const money = (n: number | string) => formatMoney(n, g.value!.currency)
const years = computed(() => [...new Set((g.value?.gifts ?? []).map((x) => Number(x.date.slice(0, 4))))])
const asked = Number(route.query.year)
const picked = ref<number | null>(asked || null)
const year = computed(() => (picked.value && years.value.includes(picked.value) ? picked.value : years.value[0]))
const shown = computed(() => (year.value ? ofYear(g.value!.gifts, year.value) : []))
const sum = computed(() => shown.value.filter((x) => x.kind === 'MONEY').reduce((s, x) => s + Math.round(Number(x.amount) * 1000), 0) / 1000)
const lines = computed((): [string, string][] => shown.value.map((x) => [`${day(x.date)}, ${x.number}${x.appeal ? `, ${x.appeal}` : ''}`, x.kind === 'GOODS' ? (x.what ?? 'Things') : money(x.amount)]))
const form = useForm()
const changing = ref<{ id: string; what: 'amount' | 'end' } | null>(null)
const amount = ref('')
async function change(id: string, action: string) {
  if (await form.submit(() => post(`${path}/promise/${id}`, { action, amount: action === 'amount' ? amountOf(amount.value) : null }))) changing.value = null
  await refetch()
}
const card = (id: string) => form.submit(async () => { await router.push({ path: `/gift/${company}/${(await post<{ key: string }>(`${path}/promise/${id}/card`)).key}`, query: { pay: '1' } }) })
const { printing, print } = usePrint<'year'>()
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-2xl space-y-5 px-4 py-8 text-sm sm:py-12">
    <div v-if="error && !g" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">We cannot find this page</h1><p class="mt-2 text-quiet">Open the link in our mail again.</p></div>
    <USkeleton v-else-if="!g" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header><p class="text-quiet">{{ g.company }}</p><h1 class="text-2xl font-semibold tracking-tight">Thank you, {{ g.name }}</h1><p v-if="g.declared" class="mt-1 text-quiet">You agreed that we claim tax back on your gifts.</p></header>
      <p v-if="form.problem.value && !form.fields.value.amount" role="alert" class="rounded-md bg-error/10 p-3 text-bad">{{ form.problem.value }}</p>
      <section v-for="p in g.promises" :key="p.id" class="panel space-y-3 p-5" aria-label="Your regular gift"><h2 class="text-lg font-semibold">{{ money(p.amount) }} {{ EVERY[p.every] }}</h2><p>{{ p.appeal ? `For ${p.appeal}. ` : '' }}{{ p.state === 'PAUSED' ? 'Paused at the moment.' : p.nextOn ? `Next on ${day(p.nextOn)}, ${p.payBy === 'CARD' ? 'from your card' : 'by your bank'}.` : '' }}</p><p v-if="p.trouble" class="rounded-md bg-warning/10 p-3">{{ p.trouble }} Please use another one.</p>
        <form v-if="changing?.id === p.id && changing.what === 'amount'" class="flex items-end gap-2" novalidate @submit.prevent="change(p.id, 'amount')"><div class="min-w-0 flex-1"><TextField v-model="amount" label="New amount" inputmode="decimal" :error="form.fields.value.amount" /></div><UButton type="submit" class="min-h-9" :loading="form.busy.value">Save</UButton></form>
        <div v-else-if="changing?.id === p.id" class="space-y-2"><p>Stop this regular gift? Nothing more is taken.</p><p class="flex gap-2"><UButton color="error" :loading="form.busy.value" @click="change(p.id, 'end')">Yes, stop it</UButton><UButton color="neutral" variant="outline" @click="changing = null">No</UButton></p></div>
        <p v-else class="flex flex-wrap gap-2"><UButton v-if="p.state === 'PAUSED'" :loading="form.busy.value" @click="change(p.id, 'resume')">Go on</UButton><UButton color="neutral" variant="outline" @click="amount = String(Number(p.amount)); changing = { id: p.id, what: 'amount' }">Another amount</UButton><UButton v-if="p.payBy === 'CARD'" color="neutral" variant="outline" @click="card(p.id)">Another card</UButton><UButton v-if="p.state === 'ACTIVE'" color="neutral" variant="outline" @click="change(p.id, 'pause')">Pause</UButton><UButton color="neutral" variant="ghost" @click="changing = { id: p.id, what: 'end' }">Stop</UButton></p>
        <p v-if="p.payBy === 'BANK'" class="text-quiet">Please change the standing order at your bank too.</p></section>
      <section class="panel space-y-4 p-5" aria-label="Your gifts"><div class="flex flex-wrap items-center justify-between gap-3"><h2 class="text-lg font-semibold">Your gifts</h2><p v-if="years.length" class="flex gap-2"><select v-model="picked" class="input w-28" aria-label="Year"><option v-if="!picked || !years.includes(picked)" :value="picked">{{ year }}</option><option v-for="y in years" :key="y" :value="y">{{ y }}</option></select><UButton color="neutral" variant="outline" icon="i-lucide-printer" @click="print('year')">Print</UButton></p></div>
        <p v-if="!years.length" class="text-quiet">Nothing has arrived yet.</p><template v-else><ul class="divide-y divide-line"><li v-for="x in shown" :key="x.key" class="flex justify-between gap-4 py-2.5"><span class="min-w-0"><RouterLink :to="`/gift/${company}/${x.key}`" class="link">{{ day(x.date) }}</RouterLink><span v-if="x.appeal" class="block break-words text-quiet">{{ x.appeal }}</span></span><span class="shrink-0 text-right tabular-nums">{{ x.kind === 'GOODS' ? x.what : money(x.amount) }}</span></li></ul><p v-if="sum" class="flex justify-between border-t border-line pt-3 text-base font-semibold"><span>In {{ year }}</span><span class="tabular-nums">{{ money(sum) }}</span></p></template></section>
      <p><RouterLink :to="`/give/${company}`" class="link">Give again</RouterLink></p>
      <PaperPrint v-if="printing" :company="g.company" :details="g.details" title="Your gifts" :under="String(year)" :to="[g.name, g.address].filter(Boolean).join('\n')" :lines :total="sum ? money(sum) : undefined"><p>We received these gifts with thanks. Nothing was given in return.</p></PaperPrint>
    </template>
  </main>
</template>
