<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { currencyDecimals, formatMoney, formatNumber } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt } from '../../core/ui/toast'
import { COVERS, KINDS, SIZES, amount, day, firstMonth, type Amount } from './kit'

/** Somebody chooses a size, sees the price, signs, and has a room. */
interface House { id: string; name: string; address: string | null; terms: string; opens: string; closes: string; noticeDays: number; pays: boolean; coverBasic: Amount; coverExtended: Amount }
interface Page { company: string; currency: string; today: string; houses: House[] }
interface Offer { room: string; size: string; kind: string; price: Amount; deposit: Amount; area: Amount; features: string[]; free: number }
interface Rented { number: string; state: string; until: string | null; first: Amount | null; pay: string | null; page: string | null }
const route = useRoute()
const router = useRouter()
const path = `/api/open/storerooms/${route.params.company as string}`
const { data: p, error } = useQuery({ queryKey: ['open-storage', path], retry: false, refetchOnWindowFocus: false, queryFn: async () => { const x = await get<Page>(path); document.title = `Rent a storage room, ${x.company}`; return x } })
const money = (n: Amount) => formatMoney(n, p.value!.currency)
const f = reactive({ house: '', startsOn: '', roomId: '', insurance: 'NONE', goodsValue: '', name: '', email: '', phone: '', secondName: '', secondEmail: '', signature: '', agreed: false, website: '' })
watch(p, (d) => { if (d && !f.house) { f.house = d.houses[0]!.id; f.startsOn = d.today } }, { immediate: true })
const house = computed(() => p.value?.houses.find((h) => h.id === f.house))
const { data: offers, error: noOffers, refetch } = useQuery({ queryKey: computed(() => ['open-storage-rooms', path, f.house, f.startsOn]), queryFn: () => get<Offer[]>(`${path}/rooms?house=${f.house}&from=${f.startsOn}`), enabled: computed(() => !!f.house && !!f.startsOn), retry: false })
watch(offers, (o) => { if (o && !o.some((x) => x.room === f.roomId)) f.roomId = '' })
const chosen = computed(() => offers.value?.find((o) => o.room === f.roomId))
const cover = computed(() => { const h = house.value; const worth = Number(amount(f.goodsValue)); return !h || f.insurance === 'NONE' || !Number.isFinite(worth) ? 0 : (worth * Number(f.insurance === 'BASIC' ? h.coverBasic : h.coverExtended)) / 100 })
const first = computed(() => (chosen.value && f.startsOn ? firstMonth(Number(chosen.value.price), f.startsOn, currencyDecimals(p.value!.currency)) : 0))
const none = computed(() => Object.keys(SIZES).filter((s) => !offers.value?.some((o) => o.size === s)))

const form = useForm()
const e = computed(() => form.fields.value)
const requestKey = crypto.randomUUID()
const done = ref<Rented | null>(null)
async function toPay(where: string) { await attempt(async () => { const { url } = await post<{ url: string }>(path + where); location.assign(url) }) }
async function rent() {
  const { house: _, ...v } = f
  const sent = await form.submit(async () => { done.value = await post<Rented>(`${path}/rent`, { ...v, roomId: f.roomId || null, startsOn: f.startsOn || null, goodsValue: amount(f.goodsValue), phone: f.phone || null, secondName: f.secondName || null, secondEmail: f.secondEmail || null, terms: house.value?.terms, requestKey }) })
  if (sent) { window.scrollTo(0, 0); if (done.value?.pay) await toPay(done.value.pay) } else if (e.value.roomId) await refetch()
}

/** Back from the page of the payment service, or from the link in the mail. */
const key = computed(() => (typeof route.query.rented === 'string' ? route.query.rented : ''))
const { data: paid } = useQuery({ queryKey: computed(() => ['open-storage-rented', key.value]), queryFn: () => get<Rented>(`${path}/rent/${key.value}`), enabled: computed(() => !!key.value), refetchInterval: (q) => (q.state.data?.state === 'HELD' ? 3000 : false), retry: false })
const result = computed(() => done.value ?? paid.value ?? null)
const confirming = ref(typeof route.query.confirm === 'string' ? route.query.confirm : '')
const confirm = () => form.submit(async () => { done.value = await post<Rented>(`${path}/confirm/${confirming.value}`); confirming.value = ''; await router.replace({ query: {} }) })

const w = reactive({ size: '', name: '', email: '', phone: '' })
const waits = useForm()
const listed = ref(false)
const wait = () => waits.submit(async () => { await post(`${path}/waiting`, { houseId: f.house, ...w, phone: w.phone || null }); listed.value = true })
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-4xl space-y-6 px-4 py-8 text-sm sm:py-12">
    <div v-if="error && !p" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">No room can be rented here now</h1><p class="mt-2 text-quiet">Please call the storage house.</p></div>
    <USkeleton v-else-if="!p" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header><p class="text-quiet">{{ p.company }}</p><h1 class="text-3xl font-semibold tracking-tight">Rent a storage room</h1></header>
      <section v-if="confirming" class="panel space-y-3 p-6"><h2 class="text-lg font-semibold">One last step</h2><p>Press the button and the room is yours.</p><p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p><UButton size="lg" :loading="form.busy.value" @click="confirm">Yes, rent the room</UButton></section>
      <section v-else-if="result" class="panel space-y-3 p-6" role="status">
        <template v-if="result.state === 'ACTIVE'"><UIcon name="i-lucide-circle-check" class="size-8 text-success" /><h2 class="text-lg font-semibold">The room is yours</h2><p>Your contract is {{ result.number }}. We sent you a mail with the link to your own page. Your code for the gate is there.</p><UButton v-if="result.page" :to="result.page" external>Open my page</UButton></template>
        <template v-else-if="result.state === 'HELD' && result.pay"><h2 class="text-lg font-semibold">The room is kept for you</h2><p>It is yours when {{ result.first === null ? 'the first payment' : money(result.first) }} is paid. That is the deposit and the first month.</p><UButton size="lg" @click="toPay(result.pay)">Pay now</UButton></template>
        <template v-else-if="result.state === 'HELD'"><UIcon name="i-lucide-mail" class="size-8 text-brand" /><h2 class="text-lg font-semibold">Please look in your mail</h2><p>We keep the room for you. Press the link in our mail and it is yours.</p></template>
        <template v-else><h2 class="text-lg font-semibold">This reservation has ended</h2><p>The room was not paid in time. You can start again.</p><a class="link" :href="route.path">Choose a room</a></template></section>
      <form v-else class="space-y-6" novalidate aria-label="Rent a room" @submit.prevent="rent">
        <section class="panel space-y-4 p-5 sm:p-6"><h2 class="text-lg font-semibold">Which room?</h2>
          <div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><FormField v-if="p.houses.length > 1" v-slot="x" label="House"><select :id="x.id" v-model="f.house" class="input"><option v-for="h in p.houses" :key="h.id" :value="h.id">{{ h.name }}</option></select></FormField><TextField v-model="f.startsOn" type="date" label="From" required :min="p.today" :error="e.startsOn" /></div>
          <p v-if="house" class="text-quiet">{{ [house.address, `open ${house.opens} to ${house.closes}`].filter(Boolean).join(', ') }}</p><p v-if="noOffers" role="alert" class="text-bad">{{ noOffers.message }}</p>
          <ul v-else-if="offers?.length" class="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-3"><li v-for="o in offers" :key="o.room"><label class="flex h-full cursor-pointer flex-col gap-1 rounded-lg border p-4" :class="f.roomId === o.room ? 'border-brand bg-brand/10' : 'border-line hover:border-brand'"><input v-model="f.roomId" type="radio" name="room" :value="o.room" class="sr-only"><b class="text-base">{{ SIZES[o.size] }}<template v-if="o.kind !== 'ROOM'">, {{ KINDS[o.kind]!.toLowerCase() }}</template></b><span class="text-quiet">{{ formatNumber(o.area) }} m²<template v-if="o.features.length">, {{ o.features.join(', ') }}</template></span><span class="mt-auto pt-2 text-lg font-semibold tabular-nums">{{ money(o.price) }}<span class="text-sm font-normal text-quiet"> a month</span></span><span class="text-quiet">{{ o.free === 1 ? 'The last one' : `${o.free} free` }}</span></label></li></ul>
          <p v-else-if="offers">Every room is taken on that day.</p><p v-if="e.roomId" role="alert" class="text-bad">{{ e.roomId }}</p>
          <details v-if="offers && none.length" class="rounded-md border border-line p-4"><summary class="cursor-pointer font-medium">Your size is not here? We tell you when one is free</summary><p v-if="listed" role="status" class="mt-3 text-success">You are on the list. We write to you.</p>
            <div v-else class="mt-4 space-y-4"><div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><FormField v-slot="x" label="Size I need" :error="waits.fields.value.size"><select :id="x.id" v-model="w.size" class="input"><option value="">Choose</option><option v-for="s in none" :key="s" :value="s">{{ SIZES[s] }}</option></select></FormField><TextField v-model="w.name" label="Name on the list" :error="waits.fields.value.name" /><TextField v-model="w.email" type="email" label="Where we write to" :error="waits.fields.value.email" /><TextField v-model="w.phone" type="tel" label="Phone on the list" :error="waits.fields.value.phone" /></div><p v-if="waits.problem.value && !Object.keys(waits.fields.value).length" role="alert" class="text-bad">{{ waits.problem.value }}</p><UButton color="neutral" variant="outline" :loading="waits.busy.value" @click="wait">Tell me</UButton></div></details></section>
        <template v-if="chosen && house">
          <section class="panel space-y-4 p-5 sm:p-6"><h2 class="text-lg font-semibold">Cover for your goods</h2><div class="flex flex-wrap gap-2" role="radiogroup" aria-label="Cover"><label v-for="(t, k) in COVERS" :key="k" class="cursor-pointer rounded-md border px-4 py-2.5" :class="f.insurance === k ? 'border-brand bg-brand/10 font-medium' : 'border-line'"><input v-model="f.insurance" type="radio" name="cover" :value="k" class="sr-only">{{ t }}</label></div>
            <TextField v-if="f.insurance !== 'NONE'" v-model="f.goodsValue" class="sm:max-w-xs" label="What your goods are worth" inputmode="decimal" :help="cover ? `This costs ${money(cover)} a month.` : undefined" :error="e.goodsValue" /><p v-if="e.insurance" role="alert" class="text-bad">{{ e.insurance }}</p></section>
          <section class="panel space-y-4 p-5 sm:p-6"><h2 class="text-lg font-semibold">You</h2><div class="grid grid-cols-1 gap-4 sm:grid-cols-3"><TextField v-model="f.name" label="Your name" required autocomplete="name" maxlength="200" :error="e.name" /><TextField v-model="f.email" type="email" label="Email" required autocomplete="email" maxlength="200" :error="e.email" /><TextField v-model="f.phone" type="tel" label="Phone" autocomplete="tel" maxlength="40" :error="e.phone" /></div>
            <details><summary class="cursor-pointer font-medium">Somebody else may come in too</summary><div class="mt-4 grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-model="f.secondName" label="Their name" maxlength="200" :error="e.secondName" /><TextField v-model="f.secondEmail" type="email" label="Their email" maxlength="200" :error="e.secondEmail" /></div></details><input v-model="f.website" class="hidden" tabindex="-1" autocomplete="off" aria-hidden="true"></section>
          <section class="panel space-y-4 p-5 sm:p-6"><h2 class="text-lg font-semibold">The contract</h2><div class="max-h-64 overflow-y-auto rounded-md border border-line p-4 whitespace-pre-line" tabindex="0" role="region" aria-label="Terms">{{ house.terms }}</div><p>You can leave with {{ house.noticeDays }} days of notice.</p>
            <TextField v-model="f.signature" class="sm:max-w-md" label="Sign with your full name" required maxlength="200" :error="e.signature" /><div><label class="flex items-start gap-2"><input v-model="f.agreed" type="checkbox" class="mt-0.5"><span>I read the terms and agree. {{ p.company }} may keep these details for the rental.</span></label><p v-if="e.agreed" role="alert" class="mt-1 text-bad">{{ e.agreed }}</p></div>
            <dl class="grid max-w-md grid-cols-[1fr_auto] gap-x-6 gap-y-1 border-t border-line pt-4 tabular-nums"><dt>First month from {{ day(f.startsOn) }}</dt><dd class="text-right">{{ money(first) }}</dd><template v-if="Number(chosen.deposit)"><dt>Deposit, which you get back</dt><dd class="text-right">{{ money(chosen.deposit) }}</dd></template><dt>Then each month</dt><dd class="text-right">{{ money(Number(chosen.price) + cover) }}</dd></dl><p class="text-quiet">Tax may be added.</p>
            <p v-if="e.terms || (form.problem.value && !Object.keys(e).length)" role="alert" class="text-bad">{{ e.terms ?? form.problem.value }}</p><UButton type="submit" size="lg" :loading="form.busy.value">{{ house.pays ? 'Rent and pay' : 'Rent the room' }}</UButton></section>
        </template>
      </form>
    </template>
  </main>
</template>
