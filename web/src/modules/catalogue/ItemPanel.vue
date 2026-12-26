<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatMoney, today } from '../../core/format'
import TogetherPanel from './TogetherPanel.vue'
import LinkInput from '../../core/records/LinkInput.vue'
import { useThumbs } from '../../core/records/thumbs'
import type { Rec, RecordType, Values } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import PhotoButton from '../../core/ui/PhotoButton.vue'
import { shrink } from '../../core/ui/pictures'
import { attempt, toast } from '../../core/ui/toast'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface Price { amount: string; currency: string; why: string[] }
const client = useQueryClient()

const customer = ref<string | null>(null)
const customerName = ref('')
const quantity = ref('1')
const date = ref(today())
const ask = computed(() => ({ item: props.record.id, customer: customer.value, quantity: quantity.value || '1', date: date.value || null }))
const price = useQuery({
  queryKey: computed(() => ['price', ask.value, props.record.version]), retry: false, placeholderData: (old: Price | undefined) => old,
  queryFn: () => post<Price>('/api/catalogue/price', ask.value),
})

const options = computed(() => (props.record.values.options as Values[] | undefined) ?? [])
const making = ref(false)
async function makeVariants() {
  making.value = true
  try {
    const made = await post<{ added: number; existing: number }>(`/api/catalogue/items/${props.record.id}/variants`)
    toast(made.added ? `Added ${made.added} variants` : 'Every variant already exists')
    await client.invalidateQueries()
  } catch (error) {
    toast((error as Error).message, true)
  }
  making.value = false
}
const variants = useQuery({
  queryKey: ['list', 'variants', props.record.id], enabled: computed(() => options.value.length > 0),
  queryFn: () => post<{ rows: Rec[]; total: number }>(`/api/records/${props.type.key}/find`, { filters: [{ field: 'variantOfId', operator: 'is', value: props.record.id }], size: 100 }),
})

const complete = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'complete', props.record.version]), queryFn: () => get<{ percent: number; missing: string[] }>(`/api/catalogue/items/${props.record.id}/complete`) })
const picture = useThumbs(computed(() => props.type.key), computed(() => [props.record.id]), ref(true))
const saving = ref(false)
async function addPicture([file]: File[]) {
  if (!file) return
  saving.value = true
  await attempt(async () => {
    const bytes = Uint8Array.from(atob(await shrink(file, 800)), (c) => c.charCodeAt(0))
    const form = new FormData()
    form.append('file', new File([bytes], 'picture.jpg', { type: 'image/jpeg' }))
    await post(`/api/files/of/${props.type.key}/${props.record.id}`, form)
  }, 'Picture saved')
  await client.invalidateQueries({ queryKey: ['side', props.type.key] })
  saving.value = false
}
</script>

<template>
  <section v-if="picture(record.id) || type.canEdit" class="panel flex items-center gap-4 p-4 text-sm" aria-label="Picture">
    <img v-if="picture(record.id)" :src="picture(record.id)!" :alt="`Picture of ${record.values.name}`" class="size-24 rounded-lg border border-line object-cover" />
    <span v-else class="grid size-24 shrink-0 place-items-center rounded-lg border border-dashed border-edge text-quiet"><UIcon name="i-lucide-image" class="size-6" /></span>
    <div class="space-y-2"><p class="text-quiet">Shown in lists and on the till.</p><PhotoButton v-if="type.canEdit && !record.archived" :label="saving ? 'Saving…' : picture(record.id) ? 'Change picture' : 'Add a picture'" @photos="addPicture" /></div>
  </section>
  <section v-if="complete.data.value?.missing.length && !record.archived" class="panel p-4 text-sm" aria-label="Still missing">
    <h2 class="flex items-center justify-between gap-2 font-semibold"><span class="flex items-center gap-2"><UIcon name="i-lucide-list-checks" class="size-4 text-quiet" />Still missing</span><span class="tabular-nums">{{ complete.data.value.percent }}% complete</span></h2>
    <div class="mt-3 h-1.5 overflow-hidden rounded-full bg-raised"><div class="h-full bg-brand" :style="{ width: `${complete.data.value.percent}%` }" /></div>
    <p class="mt-2 text-quiet">{{ complete.data.value.missing.join(', ') }}</p>
  </section>
  <section class="panel p-4 text-sm" aria-label="Price check">
    <h2 class="flex items-center gap-2 font-semibold"><UIcon name="i-lucide-tag" class="size-4 text-quiet" />Price check</h2>
    <div class="mt-3 grid grid-cols-2 gap-3">
      <FormField v-slot="x" class="col-span-2" label="Customer"><LinkInput :id="x.id" v-model="customer" link-to="contacts.contact" :label="customerName" placeholder="Anyone" @picked="customerName = $event?.label ?? ''" /></FormField>
      <FormField v-slot="x" label="Quantity"><input :id="x.id" v-model.lazy="quantity" class="input" inputmode="decimal" /></FormField>
      <FormField v-slot="x" label="On"><input :id="x.id" v-model="date" class="input" type="date" /></FormField>
    </div>
    <p v-if="price.error.value" class="mt-4 text-quiet">{{ price.error.value.message }}</p>
    <template v-else-if="price.data.value">
      <p class="mt-4 text-2xl font-semibold tabular-nums" aria-live="polite">{{ formatMoney(price.data.value.amount, price.data.value.currency) }}</p>
      <ol class="mt-2 space-y-1.5 text-quiet"><li v-for="line in price.data.value.why" :key="line" class="flex gap-2"><UIcon name="i-lucide-corner-down-right" class="mt-0.5 size-4 shrink-0" />{{ line }}</li></ol>
    </template>
  </section>

  <section v-if="options.length" class="panel p-4 text-sm" aria-label="Variants">
    <div class="flex items-center justify-between gap-3">
      <h2 class="flex items-center gap-2 font-semibold"><UIcon name="i-lucide-swatch-book" class="size-4 text-quiet" />Variants</h2>
      <UButton v-if="type.canCreate && !record.archived" color="neutral" variant="outline" :loading="making" @click="makeVariants">Create all variants</UButton>
    </div>
    <ul v-if="variants.data.value?.rows.length" class="mt-3 max-h-72 space-y-1 overflow-y-auto">
      <li v-for="v in variants.data.value.rows" :key="v.id"><RouterLink :to="`/r/${type.key}/${v.id}`" class="link">{{ v.values.name }}</RouterLink></li>
    </ul>
    <p v-else class="mt-2 text-quiet">None yet. One item is made for each combination, with its own code and price.</p>
  </section>
  <TogetherPanel :id="record.id" />
</template>
