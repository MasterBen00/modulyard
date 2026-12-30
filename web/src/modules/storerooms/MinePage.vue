<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { formatMoney } from '../../core/format'
import { attempt, toast } from '../../core/ui/toast'
import AskDialog from './AskDialog.vue'
import type { Asking } from './ask'
import { COVERS, ORDERS, ORDER_STATES, amount, day, many, spaced, type Amount, type Change, type Goods, type Order } from './kit'

/** Everything about one rental for the person who rents: the code, the bills, their boxes, and the way out. */
interface Mine {
  company: string; currency: string; today: string; number: string; state: string; house: string; address: string | null; opens: string; closes: string; room: string; start: string; end: string | null; price: Amount; change: Change | null; deposit: Amount; held: Amount
  insurance: string; goodsValue: Amount; email: string; phone: string | null; secondName: string | null; secondEmail: string | null; code: string | null; blocked: boolean; terms: string; signature: string; noticeFrom: string
  bills: { number: string; due: string; total: Amount; open: Amount; late: boolean }[]; toPay: Amount; canPay: boolean; goods: Goods[]; orders: Order[]
}
const route = useRoute()
const path = `/api/open/storerooms/${route.params.company as string}/mine/${route.params.key as string}`
const { data: m, error, refetch } = useQuery({ queryKey: ['open-storage-mine', path], retry: false, queryFn: async () => { const x = await get<Mine>(path); document.title = `Room ${x.room}, ${x.company}`; return x } })
const money = (n: Amount) => formatMoney(n, m.value!.currency)
const active = computed(() => m.value?.state === 'ACTIVE')
const asking = ref<Asking | null>(null)
const paying = ref(false)
async function pay() { paying.value = true; if (!(await attempt(async () => { const { url } = await post<{ url: string }>(`${path}/pay`); location.assign(url) }))) paying.value = false }
const leave = () => { asking.value = { title: 'I want to leave', text: 'Your room has to be empty on this day. You pay only the days until then.', button: 'Send my notice', fields: [{ key: 'until', label: 'Room is empty on', kind: 'date', value: m.value!.noticeFrom, min: m.value!.noticeFrom, required: true }], save: (v) => post(`${path}/notice`, { until: v.until || null }) } }
const details = () => { asking.value = { title: 'My details', button: 'Save', fields: [{ key: 'email', label: 'Email', kind: 'email', value: m.value!.email, required: true }, { key: 'phone', label: 'Phone', value: m.value!.phone ?? '' }], save: (v) => post(`${path}/details`, v) } }
const second = () => { asking.value = { title: 'Somebody else may come in', text: 'They get a code of their own by mail. Leave both empty to take it away.', button: 'Save', fields: [{ key: 'name', label: 'Name', value: m.value!.secondName ?? '' }, { key: 'email', label: 'Email', kind: 'email', value: m.value!.secondEmail ?? '' }], save: (v) => post(`${path}/second`, { name: v.name?.trim() || null, email: v.email?.trim() || null }) } }
const ask = (g: Goods, kind: 'RETURN' | 'DESTROY') => { const here = g.remaining - g.asked; asking.value = { title: kind === 'RETURN' ? 'Bring me my boxes' : 'Destroy my boxes', bad: kind === 'DESTROY', text: Number(g.movement) ? `This costs ${money(g.movement)} for each box.` : undefined, button: 'Ask for it', fields: [{ key: 'quantity', label: `How many of ${many(here, 'box', 'boxes')}`, kind: 'number', value: String(here), required: true }, { key: 'note', label: kind === 'RETURN' ? 'Where to, and when' : 'More words', kind: 'long' }], save: (v) => post(`${path}/goods/${g.id}`, { kind, quantity: amount(v.quantity), note: v.note?.trim() || null }) } }
async function saved() { asking.value = null; toast('Saved'); await refetch() }
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-3xl space-y-6 px-4 py-8 text-sm sm:py-12">
    <div v-if="error && !m" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">We cannot find this rental</h1><p class="mt-2 text-quiet">The link may be old. Please ask the storage house for a new one.</p></div>
    <USkeleton v-else-if="!m" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header><p class="text-quiet">{{ m.company }}</p><h1 class="text-3xl font-semibold tracking-tight">Room {{ m.room }}</h1><p class="mt-1 text-base">{{ [m.house, m.address].filter(Boolean).join(', ') }}</p></header>
      <section v-if="active" class="panel p-6 text-center" aria-label="Your code"><template v-if="m.code"><h2 class="text-quiet">Your code for the gate</h2><p class="py-2 text-4xl font-semibold tracking-wider tabular-nums">{{ spaced(m.code) }}</p><p class="text-quiet">Open from {{ m.opens }} to {{ m.closes }}</p></template><template v-else><h2 class="text-lg font-semibold text-bad">Your code does not work now</h2><p class="mt-1">A bill is late. The gate opens again when it is paid.</p></template></section>
      <p v-else class="panel p-6">{{ m.end ? `This rental ended on ${day(m.end)}.` : 'This rental has ended.' }}</p>
      <section v-if="Number(m.toPay)" class="panel flex flex-wrap items-center justify-between gap-4 p-6" aria-label="To pay"><div><h2 class="text-quiet">To pay</h2><p class="text-2xl font-semibold tabular-nums">{{ money(m.toPay) }}</p></div><UButton v-if="m.canPay" size="lg" :loading="paying" @click="pay">Pay now</UButton></section>
      <section class="panel space-y-3 p-6" aria-label="Your rental"><h2 class="text-lg font-semibold">Your rental</h2>
        <dl class="grid grid-cols-[auto_1fr] gap-x-6 gap-y-1.5"><dt class="text-quiet">Contract</dt><dd>{{ m.number }}</dd><dt class="text-quiet">Price</dt><dd>{{ money(m.price) }} a month<span v-if="m.change" class="block text-warning">{{ money(m.change.price) }} from {{ day(m.change.from) }}</span></dd><dt class="text-quiet">Since</dt><dd>{{ day(m.start) }}</dd><template v-if="m.end"><dt class="text-quiet">Last day</dt><dd>Empty on {{ day(m.end) }}</dd></template><template v-if="Number(m.deposit)"><dt class="text-quiet">Deposit</dt><dd>{{ money(m.held) }} is with us</dd></template><dt class="text-quiet">Cover</dt><dd>{{ COVERS[m.insurance] }}<template v-if="m.insurance !== 'NONE'">, goods worth {{ money(m.goodsValue) }}</template></dd><dt class="text-quiet">Mail to</dt><dd class="break-words">{{ m.email }}</dd><template v-if="m.secondName"><dt class="text-quiet">Second person</dt><dd class="break-words">{{ m.secondName }}</dd></template></dl>
        <div v-if="active" class="flex flex-wrap gap-2"><UButton color="neutral" variant="outline" @click="details">Change my details</UButton><UButton color="neutral" variant="outline" @click="second">Second person</UButton><UButton color="neutral" variant="outline" @click="leave">{{ m.end ? 'Change my last day' : 'I want to leave' }}</UButton></div>
        <details><summary class="cursor-pointer font-medium">What you signed</summary><p class="mt-3 whitespace-pre-line text-quiet">{{ m.terms }}</p><p class="mt-2">Signed by {{ m.signature }}</p></details></section>
      <section v-if="m.goods.length" class="panel p-6" aria-label="Your boxes"><h2 class="pb-2 text-lg font-semibold">Your boxes</h2><ul class="divide-y divide-line"><li v-for="g in m.goods" :key="g.id" class="flex flex-wrap items-center justify-between gap-3 py-3"><div class="min-w-0"><b class="font-medium break-words">{{ g.description }}</b><p class="text-quiet">{{ g.remaining }} of {{ many(g.quantity, 'box', 'boxes') }} here</p></div><div v-if="active && g.remaining > g.asked" class="flex gap-2"><UButton size="sm" color="neutral" variant="outline" :aria-label="`Bring back ${g.description}`" @click="ask(g, 'RETURN')">Bring back</UButton><UButton size="sm" color="neutral" variant="ghost" :aria-label="`Destroy ${g.description}`" @click="ask(g, 'DESTROY')">Destroy</UButton></div></li></ul>
        <ul v-if="m.orders.length" class="space-y-1 border-t border-line pt-3"><li v-for="o in m.orders" :key="o.id">{{ ORDERS[o.kind] }} {{ many(o.quantity, 'box', 'boxes') }}: {{ ORDER_STATES[o.state] }}<template v-if="o.doneOn"> on {{ day(o.doneOn) }}</template><span v-if="o.certificate" class="block text-quiet whitespace-pre-line">{{ o.certificate }}</span></li></ul></section>
      <section v-if="m.bills.length" class="panel p-6" aria-label="Your bills"><h2 class="pb-2 text-lg font-semibold">Your bills</h2><ul class="divide-y divide-line"><li v-for="b in m.bills" :key="b.number" class="flex flex-wrap justify-between gap-x-4 py-2"><span>{{ b.number }}<span class="block text-quiet">until {{ day(b.due) }}</span></span><span class="text-right tabular-nums">{{ money(b.total) }}<span class="block" :class="b.late ? 'text-bad' : Number(b.open) ? 'text-warning' : 'text-success'">{{ Number(b.open) ? `${money(b.open)} open` : 'Paid' }}</span></span></li></ul></section>
      <AskDialog v-if="asking" v-bind="asking" @close="asking = null" @done="saved" />
    </template>
  </main>
</template>
