<script setup lang="ts">
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatMoment, formatMoney } from '../../core/format'
import type { Rec } from '../../core/records/types'
import RunningBill from '../accounting/RunningBill.vue'
import AskDialog from './AskDialog.vue'
import FinishDialog from './FinishDialog.vue'
import OrderList from './OrderList.vue'
import type { Asking, Typed } from './ask'
import { DEPOSITS, SIZES, STEPS, amount, spaced, type Info, type Plan } from './kit'
import { copy, useSide } from './side'

/** One rental: its rooms and prices, who may come in, the deposit, the goods in the store, and the bill. */
const props = defineProps<{ record: Rec }>()
const path = `/api/storerooms/contracts/${props.record.id}`
const { data: c, error, refresh } = useSide<Info>('storerooms.contract', props.record.id, path)
const asking = ref<Asking | null>(null)
const finishing = ref(false)
const active = computed(() => c.value?.state === 'ACTIVE')
const room = computed(() => c.value?.stays.at(-1))
const price = computed(() => c.value?.changes.filter((x) => x.from <= c.value!.today).at(-1)?.price ?? room.value?.price ?? 0)
const last = computed(() => c.value?.steps.at(-1))
const send = (what: string, make: (v: Typed) => unknown) => (v: Typed) => post(`${path}/${what}`, make(v))
async function move() {
  const p = await get<Plan>(`/api/storerooms/plan?day=${c.value!.today}&house=${String(props.record.values.houseId)}`)
  const options = p.rooms.filter((r) => r.state === 'FREE').map((r) => ({ id: r.id, name: `${r.name}, ${SIZES[r.size]!.toLowerCase()}, ${formatMoney(r.price)}` }))
  asking.value = { title: 'Move to another room', text: options.length ? 'The price of the new room counts from that day on.' : 'No room of this house is free today.', button: 'Move', fields: [{ key: 'roomId', label: 'New room', kind: 'choice', options, required: true }, { key: 'day', label: 'From', kind: 'date', value: c.value!.today, required: true }], save: send('move', (v) => ({ roomId: v.roomId || null, day: v.day || null })) }
}
const notice = () => { asking.value = { title: 'Give notice', text: 'The rental ends on this day. The last month is paid by days.', button: 'Give notice', fields: [{ key: 'until', label: 'Room is empty on', kind: 'date', value: c.value!.noticeFrom, required: true }], save: send('notice', (v) => ({ until: v.until || null })) } }
const rise = () => { asking.value = { title: 'New price', text: 'The customer gets a mail about it now.', button: 'Set the price', fields: [{ key: 'price', label: 'Price a month', kind: 'number', value: String(Number(price.value)), required: true }, { key: 'day', label: 'From', kind: 'date', value: c.value!.riseFrom, required: true }], save: send('rise', (v) => ({ price: amount(v.price), day: v.day || null })) } }
const second = () => { asking.value = { title: 'Second person', text: 'They get a code of their own. Leave both empty to take it away.', button: 'Save', fields: [{ key: 'name', label: 'Name', value: c.value!.secondName ?? '' }, { key: 'email', label: 'Email', kind: 'email', value: c.value!.secondEmail ?? '' }], save: send('second', (v) => ({ name: v.name?.trim() || null, email: v.email?.trim() || null })) } }
const code = (person: string) => { asking.value = { title: 'Make a new code?', text: 'The old one stops working at once. The new one is sent by mail.', button: 'Make a new code', fields: [], save: send('code', () => ({ person })) } }
const back = () => { asking.value = { title: 'Give the deposit back', text: `${formatMoney(c.value!.held)} goes back to the customer.`, button: 'Give it back', fields: [{ key: 'accountId', label: 'Paid from', kind: 'choice', options: c.value!.accounts, value: c.value!.accounts[0]?.id, required: true }], save: send('deposit', (v) => ({ accountId: v.accountId || null })) } }
const receive = () => { asking.value = { title: 'Take boxes into the store', button: 'Take them in', fields: [{ key: 'description', label: 'What is in them', required: true }, { key: 'quantity', label: 'How many boxes', kind: 'number', value: '1', required: true }, { key: 'place', label: 'Place in the store', help: 'Such as rack 4, shelf B.', required: true }, { key: 'monthly', label: 'Price of a box for a month', kind: 'number', value: '0', required: true }, { key: 'movement', label: 'Price to bring or destroy a box', kind: 'number', value: '0', required: true }], save: send('goods', (v) => ({ ...v, quantity: amount(v.quantity), monthly: amount(v.monthly), movement: amount(v.movement) })) } }
const debt = (step: 'LIEN' | 'CLEAR') => { asking.value = { title: STEPS[step]!, bad: true, button: 'Write it down', text: 'Laws about the goods of somebody who does not pay differ. Do what the law of your country asks first, and write down how you told the customer.', fields: [{ key: 'on', label: 'Told on', kind: 'date', value: c.value!.today, required: true }, { key: 'proof', label: 'How they were told', kind: 'long', help: 'Such as the number of the registered letter.', required: true }], save: send('debt', (v) => ({ step, on: v.on || null, proof: v.proof })) } }
</script>

<template>
  <p v-if="error && !c" role="alert" class="text-bad">{{ error.message }}</p>
  <div v-else-if="c" class="space-y-4 text-sm">
    <section class="panel space-y-3 p-4" aria-label="Rental">
      <div class="flex flex-wrap items-baseline justify-between gap-2"><h2 class="font-semibold">Room {{ room?.name }}</h2><b class="tabular-nums">{{ formatMoney(price) }} a month</b></div>
      <p v-if="c.state === 'HELD'" class="text-warning">Reserved. It becomes a rental when the customer pays or confirms.</p><p v-if="c.blocked" class="text-bad">The codes do not open the gate until the bill is paid.</p>
      <ul v-if="c.stays.length > 1 || c.changes.length" class="space-y-1 text-quiet"><li v-for="s in c.stays" :key="s.from">Room {{ s.name }} from {{ formatDate(s.from) }}<template v-if="s.until"> until {{ formatDate(s.until) }}</template>, {{ formatMoney(s.price) }}</li><li v-for="x in c.changes" :key="x.from">{{ formatMoney(x.price) }} from {{ formatDate(x.from) }}, told on {{ formatDate(x.toldOn) }}</li></ul>
      <div v-if="c.canDesk && active" class="flex flex-wrap gap-2"><UButton size="sm" color="neutral" variant="outline" @click="move">Move</UButton><UButton size="sm" color="neutral" variant="outline" @click="rise">New price</UButton><UButton size="sm" color="neutral" variant="outline" @click="notice">{{ record.values.endsOn ? 'Change the last day' : 'Give notice' }}</UButton><UButton v-if="record.values.endsOn && String(record.values.endsOn) <= c.today" size="sm" @click="finishing = true">Check the room and end</UButton></div>
      <p v-if="c.page" class="flex flex-wrap gap-x-4"><a :href="c.page" target="_blank" rel="noopener" class="link">Page of the customer</a><button type="button" class="link" @click="copy(c.page)">Copy the address</button></p></section>
    <RunningBill v-if="c.state !== 'EXPIRED'" type="storerooms.contract" :id="record.id" title="Bill" empty="The first bill is on its way. Reload in a moment." />
    <section v-if="Number(c.deposit) || c.deposits.length" class="panel space-y-2 p-4" aria-label="Deposit"><h2 class="font-semibold">Deposit</h2><p>{{ formatMoney(c.held) }} of {{ formatMoney(c.deposit) }} is with us.</p>
      <ul class="text-quiet"><li v-for="(d, i) in c.deposits" :key="i">{{ DEPOSITS[d.kind] }}, {{ formatMoney(d.amount) }}, {{ formatDate(d.on) }}</li></ul><UButton v-if="c.canMoney && c.state === 'ENDED' && Number(c.held)" size="sm" color="neutral" variant="outline" @click="back">Give the deposit back</UButton></section>
    <section v-if="c.canDesk && active" class="panel space-y-3 p-4" aria-label="Who may come in"><h2 class="font-semibold">Who may come in</h2>
      <ul class="divide-y divide-line"><li v-for="p in c.passes" :key="p.person" class="flex flex-wrap items-center justify-between gap-3 py-2"><span class="min-w-0 break-words">{{ p.person === 'SECOND' ? (p.name ?? 'Second person') : 'Customer' }}<code class="block text-base tabular-nums">{{ spaced(p.code) }}</code></span><button type="button" class="link" :aria-label="`New code for ${p.person === 'SECOND' ? 'the second person' : 'the customer'}`" @click="code(p.person)">New code</button></li></ul>
      <UButton size="sm" color="neutral" variant="outline" @click="second">{{ c.secondName ? 'Change the second person' : 'Add a second person' }}</UButton></section>
    <section v-if="c.steps.length || (c.canDebt && c.blocked)" class="panel space-y-3 p-4" aria-label="Late payment"><h2 class="font-semibold">Late payment</h2><ol class="space-y-1"><li v-for="(s, i) in c.steps" :key="i"><b class="font-medium">{{ STEPS[s.step] }}</b> {{ formatDate(s.on) }}, bill {{ s.invoice }}<span v-if="s.proof" class="block text-quiet break-words">{{ s.proof }}</span></li></ol>
      <div v-if="c.canDebt && c.blocked" class="flex flex-wrap gap-2"><UButton v-if="last?.step === 'WARNING'" size="sm" color="neutral" variant="outline" @click="debt('LIEN')">Keep the goods as security</UButton><UButton v-if="last?.step === 'LIEN'" size="sm" color="error" variant="outline" @click="debt('CLEAR')">Allow clearing the room</UButton></div></section>
    <section v-if="c.goods.length || (c.canStore && active)" class="panel space-y-3 p-4" aria-label="Boxes in our store"><h2 class="font-semibold">Boxes in our store</h2>
      <ul class="divide-y divide-line"><li v-for="g in c.goods" :key="g.id" class="flex flex-wrap justify-between gap-x-3 py-2"><div class="min-w-0"><RouterLink :to="`/r/storerooms.goods/${g.id}`" class="link font-medium break-words">{{ g.description }}</RouterLink><p class="text-quiet">{{ g.number }}, {{ g.place }}</p></div><span class="tabular-nums">{{ g.remaining }} of {{ g.quantity }}</span></li></ul><OrderList v-if="c.orders.length" :orders="c.orders" />
      <UButton v-if="c.canStore && active" size="sm" color="neutral" variant="outline" @click="receive">Take boxes in</UButton></section>
    <section v-if="c.visits.length" class="panel p-4" aria-label="At the gate"><h2 class="pb-2 font-semibold">At the gate</h2><ul class="max-h-56 divide-y divide-line overflow-y-auto"><li v-for="(v, i) in c.visits" :key="i" class="flex justify-between gap-3 py-1.5"><span class="min-w-0 break-words">{{ v.who }}<span class="block text-quiet">{{ formatMoment(v.at) }}</span></span><span :class="v.allowed ? 'text-success' : 'text-bad'">{{ v.allowed ? 'Opened' : 'Stayed closed' }}</span></li></ul></section>
    <AskDialog v-if="asking" v-bind="asking" @close="asking = null" @done="asking = null; refresh()" />
    <FinishDialog v-if="finishing" :path="path" :room="room?.name ?? ''" @close="finishing = false" @done="finishing = false; refresh()" />
  </div>
</template>
