<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { currencyDecimals } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import OpenBoxes from './OpenBoxes.vue'
import OpenCards from './OpenCards.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import BillLines from './BillLines.vue'
import { type Contract, REASONS, standing, type Bill, type Part, type Usage } from './shared'

/** The customer's own subscription, opened with the private link from an email. */
interface Choice { id: string; name: string; about: string | null; period: string; perPerson: boolean; price: string; usage: string | null }
interface Mine {
  company: string; currency: string; numberFormat: string; dateFormat: string; number: string; state: string; period: string; parts: Part[]; from: string | null; to: string | null; nextOn: string | null; atEnd: 'RENEW' | 'PAUSE' | 'END'; resumeOn: string | null; endedOn: string | null
  contract: Contract | null; taxIncluded: boolean; next: Bill | null; bills: Bill[]; usage: Usage[]; owed: string; automatic: boolean; canChange: boolean; canPause: boolean; canKeep: boolean; noStart: string | null; plans: Choice[]; canPay: boolean; canSave: boolean
  stay: { text: string | null; percent: string | null; amount: string | null; periods: number } | null
}
const route = useRoute()
const base = `/api/open/subscriptions/${encodeURIComponent(route.params.token as string)}`
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['open', base], queryFn: () => get<Mine>(base), retry: false })
const main = computed(() => data.value?.parts[0])
watch(data, (d) => { if (d) document.title = `${d.parts[0]!.name}, ${d.company}` }, { immediate: true })

// Nobody is signed in here, so the company's way of writing comes with the page.
const number = (value: string | number, decimals = 0, most = decimals) => new Intl.NumberFormat(data.value!.numberFormat === 'south_asian' ? 'en-IN' : 'en-GB', { minimumFractionDigits: decimals, maximumFractionDigits: Math.max(most, decimals) }).format(value as number)
const money = (value: string) => `${data.value!.currency} ${number(value, currencyDecimals(data.value!.currency))}`
function date(value: string | null) {
  if (!value) return ''
  const [y, m, d] = value.split('-') as [string, string, string]
  const month = new Intl.DateTimeFormat('en-GB', { month: 'short', timeZone: 'UTC' }).format(new Date(`${value}T00:00:00Z`))
  return { 'dd/MM/yyyy': `${d}/${m}/${y}`, 'MM/dd/yyyy': `${m}/${d}/${y}`, 'yyyy-MM-dd': value }[data.value!.dateFormat] ?? `${Number(d)} ${month} ${y}`
}

const states: Record<string, string> = { PLANNED: 'Starts later', TRIAL: 'Free trial', ACTIVE: 'Running', PAUSED: 'Paused', ENDED: 'Ended' }
const form = useForm()
const told = ref('')
const asking = ref<'' | 'change' | 'pause' | 'cancel'>('')
const reason = ref('')
const why = ref('')
const resumeOn = ref('')
const shown = ref<string | null>(null)
function ask(what: typeof asking.value) {
  form.problem.value = ''
  form.fields.value = {}
  asking.value = what
}
async function send(path: string, body: object, text: string) {
  told.value = ''
  if (!(await form.submit(() => post(`${base}/${path}`, body)))) return
  asking.value = ''
  told.value = text
  await client.invalidateQueries({ queryKey: ['open', base] })
}

const paying = useForm()
const save = ref(true)
const pay = () => paying.submit(async () => { location.href = (await post<{ url: string }>(`${base}/pay`, { save: save.value && data.value!.canSave })).url })
const openBill = (id: string) => paying.submit(async () => { location.href = (await post<{ url: string }>(`${base}/bills/${id}/open`)).url })
const paid = computed(() => ({ yes: 'Thank you. We received your payment.', soon: 'Thank you. Your bank is still working on the payment, and you do not have to do anything.', no: 'The payment was not finished, so nothing was taken.' })[route.query.paid as string])

const offer = computed(() => {
  const s = data.value?.stay
  if (!s) return ''
  const times = s.periods === 1 ? `for the next ${data.value!.period}` : `for ${s.periods} times`
  return `${s.percent ? `${number(s.percent, 0, 2)}% off` : `${money(s.amount!)} off`} ${times}`
})

const plan = ref('')
const people = ref('')
const bill = ref<Bill | null>()
const look = useForm()
function change() {
  plan.value = main.value!.planId
  people.value = String(main.value!.quantity)
  ask('change')
}
const chosen = computed(() => data.value?.plans.find((p) => p.id === plan.value))
const perPerson = computed(() => chosen.value?.perPerson ?? main.value?.perPerson)
const wanted = computed(() => ({ planId: plan.value, people: perPerson.value ? (/^\d{1,5}$/.test(people.value.trim()) ? Number(people.value) : 0) : main.value?.quantity }))
const different = computed(() => !!main.value && (wanted.value.planId !== main.value.planId || wanted.value.people !== main.value.quantity))
let timer = 0
let turn = 0
watch([wanted, asking], () => {
  clearTimeout(timer)
  bill.value = undefined
  const mine = ++turn
  if (asking.value !== 'change' || !different.value) return
  timer = window.setTimeout(async () => {
    let found: Bill | null | undefined
    await look.submit(async () => { found = (await post<{ bill: Bill | null }>(`${base}/preview`, wanted.value)).bill })
    if (mine === turn) bill.value = found
  }, 300)
})
const now = computed(() => {
  const d = data.value!
  if (d.state === 'PLANNED') return `It starts on ${date(d.nextOn)}.`
  if (d.state === 'ENDED') return `It ended on ${date(d.endedOn)}.`
  if (d.state === 'PAUSED') return d.resumeOn ? `It starts again on ${date(d.resumeOn)}.` : 'You pay nothing while it is paused.'
  if (d.atEnd === 'END') return `You cancelled it. You can use it until ${date(d.to)}, and then it ends.`
  if (d.atEnd === 'PAUSE') return `You can use it until ${date(d.to)}, and then it pauses${d.resumeOn ? ` until ${date(d.resumeOn)}` : ''}.`
  if (d.contract?.leavesOn) return `You gave notice. It ends on ${date(d.contract.leavesOn)}, and until then it goes on as before.`
  return d.state === 'TRIAL' ? `It is free until ${date(d.to)}. After that you pay for each ${d.period}.` : `This period is from ${date(d.from)} to ${date(d.to)}. It renews on ${date(d.nextOn)}.`
})
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-2xl px-4 py-8 sm:py-14">
    <div v-if="error" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This link does not work</h1><p class="mt-2 text-sm text-quiet">Use the link in our newest email, or contact us.</p></div>
    <USkeleton v-else-if="!data" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header class="mb-6"><p class="text-sm text-quiet">{{ data.company }}</p><h1 class="text-2xl font-semibold tracking-tight break-words">{{ main!.name }}</h1></header>
      <p v-if="told" role="status" class="panel mb-4 flex items-center gap-2 p-4 text-sm"><UIcon name="i-lucide-circle-check" class="size-5 shrink-0 text-success" />{{ told }}</p>
      <UAlert v-if="paid" role="status" class="mb-4" :color="route.query.paid === 'no' ? 'warning' : 'success'" variant="subtle" :icon="route.query.paid === 'no' ? 'i-lucide-circle-alert' : 'i-lucide-circle-check'" :title="paid" />
      <div class="space-y-4">
        <section v-if="data.canPay" class="panel space-y-3 p-5 sm:p-6" aria-label="Pay">
          <h2 class="font-semibold">{{ money(data.owed) }} to pay</h2>
          <label v-if="data.canSave" class="flex items-start gap-2 text-sm"><input v-model="save" type="checkbox" class="mt-0.5 size-4 accent-brand" /><span>Use this card for the next invoices too<span class="block text-quiet">The payment service keeps the card, not us.</span></span></label>
          <p v-if="paying.problem.value" role="alert" class="text-sm text-bad">{{ paying.problem.value }}</p>
          <UButton icon="i-lucide-credit-card" :loading="paying.busy.value" @click="pay">Pay now</UButton>
        </section>
        <section class="panel p-5 sm:p-6" aria-label="Your subscription">
          <UBadge :color="data.state === 'ACTIVE' || data.state === 'TRIAL' ? 'success' : 'neutral'" variant="subtle" class="rounded-full">{{ states[data.state] }}</UBadge>
          <p class="mt-3 text-sm">{{ now }}</p>
          <ul class="mt-4 space-y-1.5 text-sm"><li v-for="p in data.parts" :key="p.planId" class="flex justify-between gap-4"><span class="min-w-0 break-words">{{ p.name }}</span><span v-if="p.perPerson || p.quantity > 1" class="text-quiet">{{ number(p.quantity) }}{{ p.perPerson ? ` ${p.unit ?? (p.quantity === 1 ? 'person' : 'people')}` : ' times' }}</span></li></ul>
          <dl v-if="data.usage.length" class="mt-4 space-y-1.5 border-t border-line pt-4 text-sm"><div v-for="u in data.usage" :key="u.unit" class="flex justify-between gap-4"><dt class="text-quiet">Used so far, {{ u.unit }}</dt><dd class="tabular-nums">{{ number(u.used, 0, 6) }}<span v-if="Number(u.included)" class="text-quiet"> of {{ number(u.included, 0, 6) }} included</span><span v-if="Number(u.prepaid)" class="block text-quiet">{{ number(u.prepaid) }} prepaid left</span></dd></div></dl>
          <p v-if="form.problem.value && !asking" role="alert" class="mt-4 text-sm text-bad">{{ form.problem.value }}</p>
          <div v-if="data.state !== 'ENDED'" class="mt-5 flex flex-wrap gap-2 border-t border-line pt-5">
            <UButton v-if="data.canKeep" icon="i-lucide-undo-2" :loading="form.busy.value" @click="send('keep', {}, 'Your subscription goes on as before.')">Keep my subscription</UButton>
            <UButton v-if="data.state === 'PAUSED' && !data.noStart" icon="i-lucide-play" :loading="form.busy.value" @click="send('resume', {}, 'Your subscription runs again.')">Start again</UButton>
            <UButton v-if="data.canChange" icon="i-lucide-arrow-up-down" @click="change">Change plan</UButton>
            <UButton v-if="data.canPause" color="neutral" variant="outline" icon="i-lucide-pause" @click="ask('pause')">Pause</UButton>
            <UButton v-if="data.atEnd !== 'END' && !data.contract?.leavesOn" color="neutral" variant="outline" icon="i-lucide-x" @click="ask('cancel')">Cancel subscription</UButton>
          </div>
          <p v-if="data.state === 'PAUSED' && data.noStart" class="mt-3 text-sm text-quiet">{{ data.noStart }}</p>
        </section>

        <OpenBoxes :base="base" :date="date" :number="number" />
        <OpenCards :base="base" />
        <section v-if="data.next && data.next.lines.length" class="panel p-5 sm:p-6" aria-label="Next invoice">
          <h2 class="font-semibold">Next invoice</h2>
          <p class="mt-0.5 mb-3 text-sm text-quiet">On {{ date(data.next.kind === 'STOP' ? data.nextOn : data.next.from) }}, as it looks today</p>
          <BillLines :bill="data.next" :money />
        </section>

        <section v-if="data.bills.length" class="panel p-5 sm:p-6" aria-label="Invoices">
          <div class="flex flex-wrap items-baseline justify-between gap-x-4"><h2 class="font-semibold">Invoices</h2><p v-if="Number(data.owed)" class="text-sm font-medium">{{ money(data.owed) }} to pay</p></div>
          <p v-if="Number(data.owed) && data.automatic" class="mt-1 text-sm text-quiet">We collect this for you.</p>
          <ul class="mt-2 divide-y divide-line text-sm">
            <li v-for="b in data.bills" :key="b.id!" class="py-2.5">
              <button type="button" class="flex w-full items-start justify-between gap-4 text-left" :aria-expanded="shown === b.id" @click="shown = shown === b.id ? null : b.id">
                <span class="min-w-0"><span class="block font-medium">{{ b.number ?? 'No invoice' }}</span><span class="block text-quiet">{{ date(b.madeOn) }}, {{ standing(b).toLowerCase() }}</span></span>
                <span class="flex shrink-0 items-center gap-1.5 tabular-nums">{{ money(b.total) }}<UIcon name="i-lucide-chevron-down" class="size-4 text-quiet transition-transform" :class="shown === b.id && 'rotate-180'" /></span>
              </button>
              <div v-if="shown === b.id" class="mt-2 rounded-lg border border-line bg-raised/40 p-3"><BillLines v-if="b.lines.length" :bill="b" :money /><p v-else>Nothing was billed for this time.</p><p v-if="Number(b.balance) && b.document === 'INVOICE'" class="mt-3">{{ money(b.balance!) }} to pay by {{ date(b.dueOn) }}</p><UButton v-if="b.document" class="mt-3" size="sm" color="neutral" variant="outline" icon="i-lucide-file-text" :loading="paying.busy.value" @click="openBill(b.id!)">Open and save as PDF</UButton></div>
            </li>
          </ul>
        </section>
        <p class="text-center text-sm text-quiet">Subscription {{ data.number }}</p>
      </div>
    </template>

    <ModalDialog v-if="asking === 'cancel' && data" title="Cancel your subscription?" @close="asking = ''">
      <form class="space-y-4" novalidate @submit.prevent="send('cancel', { reason, why: why || null }, 'Your subscription is cancelled.')">
        <p v-if="data.contract && data.to && data.contract.wouldEnd > data.to" class="text-sm">You have a contract until {{ date(data.contract.until) }}. If you cancel now, your subscription ends on {{ date(data.contract.wouldEnd) }}, and you pay until then.</p>
        <p v-else class="text-sm">{{ data.to && (data.state === 'ACTIVE' || data.state === 'TRIAL') ? `You can use it until ${date(data.to)}. After that you pay nothing more.` : 'It ends at once, and you pay nothing more.' }}</p>
        <div v-if="offer" class="rounded-lg border border-line bg-raised/40 p-4 text-sm" role="group" aria-label="An offer if you stay">
          <p class="font-medium">Stay and get {{ offer }}</p>
          <p v-if="data.stay!.text" class="mt-1 whitespace-pre-line break-words text-quiet">{{ data.stay!.text }}</p>
          <UButton class="mt-3" color="neutral" variant="outline" :loading="form.busy.value" @click="send('stay', {}, `Thank you for staying. You get ${offer}.`)">Take this and stay</UButton>
        </div>
        <FormField v-slot="x" label="Why are you leaving?" help="You do not have to answer."><select :id="x.id" v-model="why" class="input"><option value="">I would rather not say</option><option v-for="r in REASONS" :key="r[0]" :value="r[0]">{{ r[1] }}</option></select></FormField>
        <TextField v-model="reason" label="Would you like to tell us more?" maxlength="400" />
        <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <div class="flex flex-wrap gap-2"><UButton type="submit" color="error" :loading="form.busy.value">Yes, cancel it</UButton><UButton color="neutral" variant="outline" @click="asking = ''">Keep it</UButton></div>
      </form>
    </ModalDialog>
    <ModalDialog v-if="asking === 'pause' && data" title="Pause your subscription?" @close="asking = ''">
      <form class="space-y-4" novalidate @submit.prevent="send('pause', { resumeOn: resumeOn || null }, 'Your subscription will pause.')">
        <p class="text-sm">You can use it until {{ date(data.to) }}. Then it pauses, and you pay nothing until it starts again.</p>
        <TextField v-model="resumeOn" type="date" label="Start again on" help="Leave this empty to start it again yourself." :error="form.fields.value.resumeOn" />
        <p v-if="form.problem.value && !form.fields.value.resumeOn" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Pause</UButton>
      </form>
    </ModalDialog>
    <ModalDialog v-if="asking === 'change' && data" title="Change your plan" wide @close="asking = ''">
      <form class="space-y-4" novalidate @submit.prevent="send('change', { ...wanted, expected: bill?.total }, 'Your plan is changed.')">
        <fieldset v-if="data.plans.length" class="space-y-2">
          <legend class="sr-only">Plan</legend>
          <label v-for="p in data.plans" :key="p.id" class="flex cursor-pointer items-start gap-3 rounded-lg border p-3 text-sm" :class="plan === p.id ? 'border-brand bg-brand/5' : 'border-line'">
            <input v-model="plan" type="radio" name="plan" :value="p.id" class="mt-0.5" />
            <span class="min-w-0 flex-1"><span class="font-medium">{{ p.name }}</span><span v-if="p.id === main!.planId" class="text-quiet"> (you have this)</span><span v-if="p.about" class="block whitespace-pre-line text-quiet">{{ p.about }}</span></span>
            <span class="shrink-0 text-right tabular-nums">{{ money(p.price) }}<span class="block text-quiet">each {{ p.period }}{{ p.usage ? `, plus ${p.usage}` : '' }}</span></span>
          </label>
        </fieldset>
        <TextField v-if="perPerson" v-model="people" label="People" inputmode="numeric" class="max-w-28" :error="look.fields.value.people" />
        <section v-if="different && (look.busy.value || bill !== undefined)" class="rounded-lg border border-line bg-raised/40 p-4" aria-label="What you pay now" aria-live="polite">
          <USkeleton v-if="bill === undefined" class="h-16 w-full" aria-label="Loading" />
          <p v-else-if="!bill" class="text-sm">You pay nothing now. The new plan counts when your next period starts.</p>
          <BillLines v-else :bill="bill" :money total="You pay now" />
        </section>
        <p v-if="form.problem.value || (look.problem.value && !look.fields.value.people)" role="alert" class="text-sm text-bad">{{ form.problem.value || look.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value" :disabled="!different || bill === undefined">Change plan</UButton>
      </form>
    </ModalDialog>
  </main>
</template>
