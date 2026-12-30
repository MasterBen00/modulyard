<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatMoney } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt } from '../../core/ui/toast'
import SelectField from './SelectField.vue'
import { API, decimal, rateName, textOrNull, words, type Order, type Rate } from './kit'
import { photo } from './photo'

const client = useQueryClient()
const router = useRouter()
const { data: rates, error } = useQuery({ queryKey: ['laundry', 'rates'], queryFn: () => get<Rate[]>(API + '/rates') })
const options = computed(() => (rates.value ?? []).map((r) => ({ value: r.id, label: `${rateName(r)} · ${formatMoney(r.price)}` })))
const unit = (key: string) => rates.value?.find((r) => r.id === key)?.unit
const line = () => ({ key: crypto.randomUUID(), rateId: '', count: '1', kg: '', colour: '', brand: '', stains: '', damage: '', declaredValue: '', wishes: '', noTumble: false, noBleach: false, noChemicals: '', maxHeat: '', prepaidId: null as string | null, photo: null as File | null })
const order = reactive({ requestId: crypto.randomUUID(), contactId: null as string | null, express: false, accountSale: false, promisedOn: '', note: '', lines: [line()] })
const form = useForm()
const fields = computed(() => form.fields.value)
const fileOf = (event: Event) => (event.target as HTMLInputElement).files?.[0] ?? null

async function take() {
  let saved: Order | undefined
  if (!(await form.submit(async () => {
    saved = await post<Order>(API + '/orders', {
      ...order, accountSale: !!order.contactId && order.accountSale, promisedOn: order.promisedOn || null, note: textOrNull(order.note),
      lines: order.lines.map(({ key, photo, ...l }) => ({
        ...l, count: unit(l.rateId) === 'KG' ? 1 : decimal(l.count), kg: decimal(l.kg), declaredValue: decimal(l.declaredValue),
        wishes: words(l.wishes), noChemicals: words(l.noChemicals), maxHeat: decimal(l.maxHeat), prepaidId: order.contactId && unit(l.rateId) === 'PIECE' ? l.prepaidId : null,
      })),
    })
  }))) return
  if (!saved) return
  let offset = 0
  for (const l of order.lines) {
    const count = unit(l.rateId) === 'KG' ? 1 : Number(l.count)
    if (l.photo) {
      const file = l.photo
      for (const piece of saved.pieces.slice(offset, offset + count))
        await attempt(() => photo(API + `/pieces/${piece.id}/photo`, file))
    }
    offset += count
  }
  await client.invalidateQueries({ queryKey: ['laundry'] })
  await router.push(`/r/laundry.ticket/${saved.id}`)
}
</script>

<template>
  <PageHeader title="Take an order" :back="{ to: '/laundry/counter', title: 'Laundry counter' }" />
  <p v-if="error" class="text-bad" role="alert">{{ error.message }}</p>
  <p v-else-if="rates && !rates.length" class="panel max-w-2xl p-4">Add a <RouterLink class="link" to="/r/laundry.rate">laundry price</RouterLink> to take orders.</p>
  <form v-else-if="rates" class="max-w-3xl space-y-4" novalidate @submit.prevent="take">
    <section class="panel grid gap-4 p-4 sm:grid-cols-2">
      <FormField v-slot="f" label="Customer" help="Leave empty for a walk-in." :error="fields.contactId">
        <LinkInput :id="f.id" v-model="order.contactId" link-to="contacts.contact" where="customer=true" :invalid="f.invalid" :describedby="f.describedby" />
      </FormField>
      <TextField v-model="order.promisedOn" label="Promised day" type="date" help="Leave empty to use the next day with room." :error="fields.promisedOn" />
      <label class="flex items-center gap-2 text-sm"><input v-model="order.express" type="checkbox"> Express with surcharge</label>
      <label v-if="order.contactId && can('laundry.account.allow')" class="flex items-center gap-2 text-sm"><input v-model="order.accountSale" type="checkbox"> On account</label>
      <div class="sm:col-span-2"><TextField v-model="order.note" label="Order note" maxlength="2000" :error="fields.note" /></div>
    </section>
    <fieldset v-for="(l, i) in order.lines" :key="l.key" class="panel min-w-0 space-y-4 p-4">
      <legend class="px-1 text-sm font-semibold">Laundry line {{ i + 1 }}</legend>
      <div class="grid gap-3 sm:grid-cols-2">
        <SelectField v-model="l.rateId" label="Price and service" placeholder="Choose a price" required :options="options" :error="fields.rateId" />
        <TextField v-if="unit(l.rateId) === 'KG'" v-model="l.kg" label="Weight in kg" inputmode="decimal" required :error="fields.kg" />
        <TextField v-else v-model="l.count" label="Number of pieces" inputmode="numeric" required :error="fields.count" />
        <TextField v-model="l.colour" label="Colour" maxlength="60" :error="fields.colour" />
        <TextField v-model="l.brand" label="Brand" maxlength="80" :error="fields.brand" />
      </div>
      <details class="rounded-md border border-line p-3">
        <summary class="cursor-pointer text-sm font-medium">Stains, damage and care</summary>
        <div class="mt-3 grid gap-3 sm:grid-cols-2">
          <TextField v-model="l.stains" label="Stains" maxlength="1000" :error="fields.stains" />
          <TextField v-model="l.damage" label="Damage" maxlength="1000" :error="fields.damage" />
          <TextField v-model="l.declaredValue" label="Declared value per tag" inputmode="decimal" :error="fields.declaredValue" />
          <TextField v-model="l.wishes" label="Wishes" placeholder="Starch, hanger, folded" :error="fields.wishes" />
          <TextField v-model="l.maxHeat" label="Highest temperature in °C" inputmode="numeric" :error="fields.maxHeat" />
          <TextField v-model="l.noChemicals" label="Chemicals to avoid" help="Use the names on your machine programs." :error="fields.noChemicals" />
          <FormField v-slot="f" label="Damage photo"><input :id="f.id" class="input min-w-0 w-full text-sm" type="file" accept="image/jpeg,image/png,image/webp" @change="l.photo = fileOf($event)" /></FormField>
          <label class="flex items-center gap-2 text-sm"><input v-model="l.noTumble" type="checkbox"> Do not tumble</label>
          <label class="flex items-center gap-2 text-sm"><input v-model="l.noBleach" type="checkbox"> Do not bleach</label>
        </div>
      </details>
      <FormField v-if="order.contactId && unit(l.rateId) === 'PIECE'" v-slot="f" label="Prepaid package" :error="fields.prepaidId">
        <LinkInput :key="order.contactId" :id="f.id" v-model="l.prepaidId" link-to="laundry.prepaid" :where="`contactId=${order.contactId}`" :invalid="f.invalid" :describedby="f.describedby" />
      </FormField>
      <UButton v-if="order.lines.length > 1" color="neutral" variant="ghost" size="sm" :aria-label="`Remove laundry line ${i + 1}`" @click="order.lines.splice(i, 1)">Remove line</UButton>
    </fieldset>
    <p v-if="fields.lines" role="alert" class="text-bad">{{ fields.lines }}</p>
    <p v-else-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p>
    <div class="flex flex-wrap gap-2">
      <UButton color="neutral" variant="outline" icon="i-lucide-plus" @click="order.lines.push(line())">Add line</UButton>
      <UButton type="submit" :loading="form.busy.value">Save order</UButton>
    </div>
  </form>
</template>
