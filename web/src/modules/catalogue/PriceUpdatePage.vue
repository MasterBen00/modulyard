<script setup lang="ts">
import { useQueryClient } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { post } from '../../core/api'
import { formatMoney, formatNumber } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt } from '../../core/ui/toast'

interface NewPrice { id: string; version: number; name: string; code: string | null; from: string; to: string }
const client = useQueryClient()
const form = useForm()
const categoryId = ref<string | null>(null)
const brandId = ref<string | null>(null)
const by = ref<'percent' | 'amount'>('percent')
const change = ref('')
const roundTo = ref('')
const preview = ref<{ prices: NewPrice[]; total: number } | null>(null)
const left = ref(new Set<string>())
const saving = ref(false)
watch([categoryId, brandId, by, change, roundTo], () => { preview.value = null })

const look = () => form.submit(async () => {
  preview.value = await post('/api/catalogue/price-update/preview', { categoryId: categoryId.value, brandId: brandId.value, [by.value]: change.value || null, roundTo: roundTo.value || null })
  left.value = new Set()
})
const changing = () => preview.value!.prices.filter((p) => !left.value.has(p.id) && Number(p.from) !== Number(p.to))
function toggle(id: string) {
  if (!left.value.delete(id)) left.value.add(id)
}
async function save() {
  saving.value = true
  const prices = changing()
  if (await attempt(() => post('/api/catalogue/price-update', { prices }), `Changed ${prices.length} prices`)) {
    preview.value = null
    change.value = ''
    await client.invalidateQueries()
  }
  saving.value = false
}
</script>

<template>
  <PageHeader title="Change prices" note="See every new sales price first. Nothing is saved until you say so." />
  <form class="panel grid items-start gap-5 p-5 sm:grid-cols-2 sm:p-6 lg:grid-cols-3" novalidate @submit.prevent="look">
    <FormField v-slot="x" label="Category"><LinkInput :id="x.id" v-model="categoryId" link-to="catalogue.category" placeholder="All categories" /></FormField>
    <FormField v-slot="x" label="Brand"><LinkInput :id="x.id" v-model="brandId" link-to="catalogue.brand" placeholder="All brands" /></FormField>
    <FormField v-slot="x" label="Change by"><select :id="x.id" v-model="by" class="input"><option value="percent">A percentage</option><option value="amount">An amount</option></select></FormField>
    <TextField v-model="change" :label="by === 'percent' ? 'Percent' : 'Amount'" help="Use a minus sign to lower prices." inputmode="text" :error="form.fields.value[by]" />
    <TextField v-model="roundTo" label="Round to" help="Such as 5 or 0.50. Leave empty for normal rounding." inputmode="decimal" :error="form.fields.value.roundTo" />
    <div class="sm:col-span-full"><UButton type="submit" icon="i-lucide-eye" :loading="form.busy.value">Preview</UButton></div>
    <p v-if="form.problem.value" role="alert" class="text-sm text-bad sm:col-span-full">{{ form.problem.value }}</p>
  </form>

  <template v-if="preview">
    <p v-if="!preview.prices.length" class="panel mt-6 p-5 text-sm text-quiet">No items with a sales price match this.</p>
    <template v-else>
      <div class="mt-6 mb-3 flex flex-wrap items-center justify-between gap-3">
        <h2 class="font-semibold">{{ formatNumber(changing().length) }} prices will change</h2>
        <UButton :loading="saving" :disabled="!changing().length" @click="save">Save new prices</UButton>
      </div>
      <p v-if="preview.total > preview.prices.length" class="mb-3 text-sm text-quiet">Showing the first {{ preview.prices.length }} of {{ formatNumber(preview.total) }}. Choose a category to do the rest in parts.</p>
      <div class="panel overflow-x-auto">
        <table class="table">
          <thead><tr><th class="w-10"><span class="sr-only">Change</span></th><th>Item</th><th class="text-right">Now</th><th class="text-right">New</th></tr></thead>
          <tbody>
            <tr v-for="p in preview.prices" :key="p.id" :class="left.has(p.id) && 'text-quiet'">
              <td><input type="checkbox" :checked="!left.has(p.id)" :aria-label="`Change ${p.name}`" @change="toggle(p.id)" /></td>
              <td>{{ p.name }}<span v-if="p.code" class="block text-xs text-quiet">{{ p.code }}</span></td>
              <td class="text-right tabular-nums">{{ formatMoney(p.from) }}</td>
              <td class="text-right font-medium tabular-nums">{{ formatMoney(left.has(p.id) ? p.from : p.to) }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </template>
  </template>
</template>
