<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, post } from '../../core/api'
import { formatMoney } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { count, typed, useRefresh } from './stops'

/** Live prices of the connected courier service. Choosing one buys the label. */
interface Place { name: string | null; street: string | null; street2: string | null; town: string | null; region: string | null; postcode: string | null; country: string | null }
interface Rate { id: string; courier: string; service: string; price: string; currency: string; ours: boolean; days: number | null }
interface Prices { shipment: string; rates: Rate[]; notes: string[] }
const props = defineProps<{ job: string }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const asking = useForm()
const buying = useForm()
const { data } = useQuery({ queryKey: ['delivery', 'booking', props.job], queryFn: () => get<{ address: string; to: Place; weight: string | null; currency: string }>(`/api/delivery/jobs/${props.job}/courier-booking`), gcTime: 0 })
const to = ref({ name: '', street: '', street2: '', town: '', region: '', postcode: '', country: '' })
const size = ref({ weight: '', length: '', width: '', height: '' })
watch(data, (d) => {
  if (!d) return
  for (const k of Object.keys(to.value) as (keyof Place)[]) to.value[k] = d.to[k] ?? ''
  size.value.weight = d.weight ?? ''
}, { immediate: true })
const prices = ref<Prices>()
const chosen = ref('')
const price = ref('')
const rate = computed(() => prices.value?.rates.find((r) => r.id === chosen.value))
function choose(r: Rate) { chosen.value = r.id; price.value = r.ours ? r.price : '' }
// Prices belong to exactly this parcel. After a change they are asked again.
watch([to, size], () => { prices.value = undefined; chosen.value = '' }, { deep: true })
async function ask() {
  const s = size.value
  await asking.submit(async () => {
    const found = await post<Prices>(`/api/delivery/jobs/${props.job}/courier-prices`, { to: to.value, weight: typed(s.weight) || null, length: typed(s.length) || null, width: typed(s.width) || null, height: typed(s.height) || null })
    prices.value = found
    if (found.rates.length) choose(found.rates[0]!)
  })
}
async function book() {
  const r = rate.value!
  if (!(await buying.submit(() => post(`/api/delivery/jobs/${props.job}/courier-booking`, { shipment: prices.value!.shipment, rate: r.id, courier: r.courier, service: r.service, price: typed(price.value) || null })))) return
  toast('The label is on its way')
  emit('close')
  await refresh()
}
</script>

<template>
  <ModalDialog title="Book a courier" wide @close="emit('close')">
    <div v-if="data" class="space-y-5 text-sm">
      <form class="space-y-4" novalidate @submit.prevent="ask">
        <p class="whitespace-pre-line text-quiet">On the job: {{ data.address }}</p>
        <div class="grid gap-4 sm:grid-cols-2">
          <TextField v-model="to.name" label="Name" :error="asking.fields.value.name" /><TextField v-model="to.street" label="Street and number" :error="asking.fields.value.street" />
          <TextField v-model="to.street2" label="More address" :error="asking.fields.value.street2" /><TextField v-model="to.town" label="Town" :error="asking.fields.value.town" />
          <TextField v-model="to.region" label="State or region" :error="asking.fields.value.region" /><TextField v-model="to.postcode" label="Postcode" :error="asking.fields.value.postcode" />
          <TextField v-model="to.country" label="Country, two letters" :error="asking.fields.value.country" /><TextField v-model="size.weight" label="Weight, kg" inputmode="decimal" :error="asking.fields.value.weight" />
        </div>
        <div class="grid grid-cols-3 gap-3"><TextField v-model="size.length" label="Length, cm" inputmode="decimal" :error="asking.fields.value.length" /><TextField v-model="size.width" label="Width, cm" inputmode="decimal" :error="asking.fields.value.width" /><TextField v-model="size.height" label="Height, cm" inputmode="decimal" :error="asking.fields.value.height" /></div>
        <p v-if="asking.problem.value && !Object.keys(asking.fields.value).length" role="alert" class="text-bad">{{ asking.problem.value }}</p>
        <UButton type="submit" :color="prices ? 'neutral' : 'primary'" :variant="prices ? 'outline' : 'solid'" icon="i-lucide-scale" :loading="asking.busy.value">Get prices</UButton>
      </form>
      <form v-if="prices" class="space-y-4 border-t border-line pt-4" novalidate @submit.prevent="book">
        <p v-if="!prices.rates.length">No courier takes this parcel.</p>
        <div v-else role="radiogroup" aria-label="Price" class="space-y-2">
          <label v-for="r in prices.rates" :key="r.id" class="flex items-start gap-3 rounded-xl border p-3" :class="chosen === r.id ? 'border-brand ring-1 ring-brand' : 'border-line'">
            <input type="radio" name="rate" class="mt-1" :value="r.id" :checked="chosen === r.id" @change="choose(r)" />
            <span class="min-w-0 flex-1"><span class="font-medium">{{ r.courier }}</span><span class="block text-quiet">{{ r.service }}{{ r.days === null ? '' : `, ${count(r.days, 'day')}` }}</span></span>
            <span class="shrink-0 font-semibold tabular-nums">{{ r.ours ? formatMoney(r.price) : `${r.price} ${r.currency}` }}</span>
          </label>
        </div>
        <p v-for="n in prices.notes" :key="n" class="text-quiet">{{ n }}</p>
        <TextField v-if="rate && !rate.ours" v-model="price" :label="`What ${rate.price} ${rate.currency} is in ${data.currency}`" inputmode="decimal" :error="buying.fields.value.price" />
        <p v-if="buying.problem.value && !buying.fields.value.price" role="alert" class="text-bad">{{ buying.problem.value }}</p>
        <UButton v-if="rate" type="submit" icon="i-lucide-tag" :loading="buying.busy.value">Buy the label</UButton>
      </form>
    </div>
  </ModalDialog>
</template>
