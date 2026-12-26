<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { post } from '../../core/api'
import { formatMoney } from '../../core/format'
import { records } from '../../core/records/client'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

/** Puts many items of the catalogue in the store at once. */
const router = useRouter()
const client = useQueryClient()
const typed = ref('')
const search = ref('')
const page = ref(0)
let timer = 0
watch(typed, (t) => { clearTimeout(timer); timer = window.setTimeout(() => { search.value = t; page.value = 0 }, 250) })
const SIZE = 50
const { data, error } = useQuery({ queryKey: computed(() => ['website-items', search.value, page.value]), queryFn: () => records('catalogue.item').find({ search: search.value, page: page.value, size: SIZE, sort: 'name', filters: [{ field: 'state', operator: 'is', value: 'ACTIVE' }, { field: 'variantOfId', operator: 'empty', value: null }] }) })
const chosen = ref(new Set<string>())
const all = computed(() => !!data.value?.rows.length && data.value.rows.every((r) => chosen.value.has(r.id)))
function turn(ids: string[], on: boolean) {
  const next = new Set(chosen.value)
  for (const id of ids) { if (on) next.add(id); else next.delete(id) }
  chosen.value = next
}
const online = ref(true)
const form = useForm()
async function add() {
  let added = 0
  if (!(await form.submit(async () => { added = (await post<{ added: number }>('/api/website/products', { items: [...chosen.value], online: online.value })).added }))) return
  toast(added === chosen.value.size ? `${added} added` : `${added} added. The others were there already.`)
  await client.invalidateQueries({ queryKey: ['list'] })
  await router.push('/r/website.product')
}
</script>

<template>
  <PageHeader title="Add products to the store" note="Choose items from your catalogue. Prices and stock stay in one place." :back="{ to: '/r/website.product', title: 'Products in the store' }" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <form v-else class="max-w-3xl space-y-4" @submit.prevent="add">
    <TextField v-model="typed" label="Search" type="search" autocomplete="off" />
    <div class="panel overflow-x-auto">
      <table class="w-full text-sm">
        <thead><tr class="border-b border-line text-left text-quiet"><th class="w-10 px-4 py-2.5"><input type="checkbox" aria-label="All on this page" :checked="all" @change="turn(data?.rows.map((r) => r.id) ?? [], !all)" /></th><th class="py-2.5 font-medium">Item</th><th class="px-4 py-2.5 text-right font-medium">Price</th></tr></thead>
        <tbody>
          <tr v-for="r in data?.rows" :key="r.id" class="border-b border-line last:border-0">
            <td class="px-4 py-2.5"><input :id="`item-${r.id}`" type="checkbox" :checked="chosen.has(r.id)" @change="turn([r.id], !chosen.has(r.id))" /></td>
            <td class="py-2.5"><label :for="`item-${r.id}`">{{ r.values.name }}<span v-if="r.values.code" class="ml-2 text-quiet">{{ r.values.code }}</span></label></td>
            <td class="px-4 py-2.5 text-right tabular-nums"><template v-if="r.values.salesPrice">{{ formatMoney(r.values.salesPrice) }}</template><span v-else class="text-quiet">No price</span></td>
          </tr>
          <tr v-if="data && !data.rows.length"><td colspan="3" class="px-4 py-6 text-quiet">Nothing was found.</td></tr>
        </tbody>
      </table>
    </div>
    <div v-if="data && data.total > SIZE" class="flex items-center gap-3 text-sm">
      <UButton color="neutral" variant="outline" :disabled="!page" @click="page--">Back</UButton><span>Page {{ page + 1 }} of {{ Math.ceil(data.total / SIZE) }}</span><UButton color="neutral" variant="outline" :disabled="(page + 1) * SIZE >= data.total" @click="page++">Next</UButton>
    </div>
    <label class="flex items-start gap-2.5 text-sm"><input v-model="online" type="checkbox" class="mt-0.5" /><span><span class="font-medium">Sell them online at once</span><span class="block text-quiet">Items without a price wait until they have one.</span></span></label>
    <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" :disabled="!chosen.size" :loading="form.busy.value">{{ chosen.size ? `Add ${chosen.size}` : 'Add' }}</UButton>
  </form>
</template>
