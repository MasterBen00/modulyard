<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { post } from '../../core/api'
import { formatMoney } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { EVERY, amountOf, withTax, type Giving } from './kit'

/** Once or regularly, how much, and who. */
const props = defineProps<{ company: string; name: string; currency: string; giving: Giving; appeal?: string; page?: string; person?: string }>()
const router = useRouter()
const money = (n: number | string) => formatMoney(n, props.currency)
const every = ref('')
const chosen = ref(props.giving.amounts[Math.min(1, props.giving.amounts.length - 1)]?.amount ?? '')
const other = ref('')
const amount = computed(() => amountOf(other.value.trim() || String(chosen.value)))
const how = ref('')
const card = computed(() => (every.value ? props.giving.cards : props.giving.payNow))
const later = computed(() => !card.value || (how.value === 'BANK' && !!props.giving.howToPay))
const possible = computed(() => card.value || !!props.giving.howToPay)
const v = ref({ name: '', email: '', phone: '', address: '', anonymous: false, inMemory: '', message: '', tax: false, agreed: false, website: '' })
const form = useForm()
const said = (s: string) => s.trim() || null
async function give() {
  let key = ''
  const x = v.value
  if (!(await form.submit(async () => { key = (await post<{ key: string }>(`/api/open/charity/${props.company}/give`, { ...x, appeal: props.appeal ?? null, page: props.page ?? null, amount: amount.value, every: every.value || null, later: later.value, phone: said(x.phone), address: x.tax ? said(x.address) : null, inMemory: said(x.inMemory), message: said(x.message) })).key }))) return
  await router.push({ path: `/gift/${props.company}/${key}`, query: later.value ? {} : { pay: '1' } })
}
</script>

<template>
  <form class="panel space-y-5 p-5 text-sm" novalidate aria-label="Give" @submit.prevent="give">
    <h2 class="text-lg font-semibold">{{ person ? `Give for ${person}` : 'Give' }}</h2>
    <div class="grid grid-cols-2 gap-2 sm:grid-cols-4" role="group" aria-label="How often"><button v-for="(name, key) in { '': 'Once', MONTH: 'Monthly', QUARTER: 'Quarterly', YEAR: 'Yearly' }" :key="key" type="button" class="min-h-10 rounded-md border px-2" :class="every === key ? 'border-brand bg-brand text-white dark:text-black' : 'border-line hover:border-brand'" :aria-pressed="every === key" @click="every = key">{{ name }}</button></div>
    <div><ul class="grid gap-2" :class="giving.amounts.some((a) => a.text) ? 'grid-cols-1' : 'grid-cols-2'"><li v-for="a in giving.amounts" :key="a.amount"><button type="button" class="flex min-h-11 w-full items-center gap-3 rounded-md border px-3 py-2 text-left" :class="!other.trim() && chosen === a.amount ? 'border-brand bg-brand/10' : 'border-line hover:border-brand'" :aria-pressed="!other.trim() && chosen === a.amount" @click="chosen = a.amount; other = ''"><b class="tabular-nums">{{ money(a.amount) }}</b><span v-if="a.text" class="text-quiet">{{ a.text }}</span></button></li></ul>
      <div class="mt-3"><TextField v-model="other" :label="giving.amounts.length ? 'Or another amount' : 'Amount'" inputmode="decimal" :error="form.fields.value.amount" /></div></div>
    <div class="space-y-4 border-t border-line pt-4"><TextField v-model="v.name" label="Your name" required maxlength="200" autocomplete="name" :error="form.fields.value.name" /><TextField v-model="v.email" type="email" label="Email" required maxlength="200" autocomplete="email" help="Your receipt is sent here." :error="form.fields.value.email" /><input v-model="v.website" class="hidden" tabindex="-1" autocomplete="off" aria-hidden="true"><label class="flex items-start gap-2"><input v-model="v.anonymous" type="checkbox" class="mt-0.5"><span>Do not show my name on the page</span></label>
      <details><summary class="cursor-pointer">Add a message, or give in memory of somebody</summary><div class="mt-3 space-y-4"><TextField v-model="v.inMemory" label="In memory of" maxlength="200" :error="form.fields.value.inMemory" /><FormField v-slot="x" label="A few words" help="Everybody can read them." :error="form.fields.value.message"><textarea :id="x.id" v-model="v.message" class="input min-h-20" maxlength="1000" /></FormField></div></details></div>
    <div v-if="giving.taxText" class="space-y-3 rounded-md bg-brand/5 p-3"><label class="flex items-start gap-2"><input v-model="v.tax" type="checkbox" class="mt-0.5"><span><b class="block">Make it {{ money(withTax(amount ?? 0, giving.taxPercent) + (amount ?? 0)) }}, at no cost to you</b>{{ giving.taxText }}</span></label><FormField v-if="v.tax" v-slot="x" label="Your address, for the tax office" required :error="form.fields.value.address"><textarea :id="x.id" v-model="v.address" class="input min-h-16" maxlength="500" autocomplete="street-address" /></FormField></div>
    <fieldset v-if="card && giving.howToPay" class="space-y-2 border-t border-line pt-4"><legend class="sr-only">Payment</legend><label class="flex items-center gap-2"><input v-model="how" type="radio" value="">Pay online now</label><label class="flex items-center gap-2"><input v-model="how" type="radio" value="BANK">Pay with my bank</label></fieldset>
    <div class="border-t border-line pt-4"><label class="flex items-start gap-2"><input v-model="v.agreed" type="checkbox" class="mt-0.5"><span>{{ name }} may keep these details for my gift.</span></label><p v-if="form.fields.value.agreed" class="mt-1 text-bad">{{ form.fields.value.agreed }}</p></div>
    <p v-if="!possible" class="rounded-md bg-warning/10 p-3">You cannot give here at the moment. Please contact us.</p>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" size="lg" block :loading="form.busy.value" :disabled="!possible || !amount">{{ amount ? `Give ${money(amount)}${every ? ` ${EVERY[every]}` : ''}` : 'Choose an amount' }}</UButton>
    <p v-if="every" class="text-quiet">You can change or stop it on your own page at any time.</p>
  </form>
</template>
