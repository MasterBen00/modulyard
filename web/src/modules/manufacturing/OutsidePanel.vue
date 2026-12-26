<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatNumber, today } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import LotsField from './LotsField.vue'
import { readLots } from './lots'

/** What is still with the other company, what came back, and its bill. */
const props = defineProps<{ type: RecordType; record: Rec }>()
interface View { open: string; toBill: string; tracking: string; last: boolean; bills: { id: string; state: string }[]; reasons: { id: string; name: string }[]; mayWork: boolean; mayBill: boolean }
const client = useQueryClient()
const router = useRouter()
const url = computed(() => `/api/manufacturing/outside/${props.record.id}`)
const { data, error } = useQuery({ queryKey: computed(() => ['list', 'outside', props.record.id, props.record.version]), queryFn: () => get<View>(url.value) })
const late = computed(() => props.record.values.state === 'SENT' && (props.record.values.dueOn as string) < today())
const asking = ref(false)
const form = useForm()
const v = ref({ good: '', lost: '', reason: '', note: '', price: '', lots: '' })
function ask() {
  v.value = { good: String(Number(data.value!.open)), lost: '', reason: '', note: '', price: props.record.values.price == null ? '' : String(Number(props.record.values.price)), lots: '' }
  asking.value = true
}
const track = computed(() => !!data.value?.last && data.value.tracking !== 'NONE' && Number(v.value.good) > 0)
async function save() {
  if (!(await form.submit(() => post(`${url.value}/back`, { good: v.value.good || 0, lost: v.value.lost || 0, reason: v.value.reason || null, note: v.value.note || null, price: v.value.price || null, lots: track.value ? readLots(v.value.lots) : [] })))) return
  toast('Written down')
  asking.value = false
  await client.invalidateQueries()
}
async function bill() {
  await attempt(async () => {
    const made = await post<{ id: string }>(`${url.value}/bill`)
    await client.invalidateQueries()
    await router.push(`/r/accounting.bill/${made.id}`)
  })
}
</script>

<template>
  <p v-if="error" role="alert" class="panel p-4 text-sm text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-32 rounded-xl" aria-label="Loading" />
  <section v-else class="panel space-y-3 p-4 text-sm" aria-label="Back from outside">
    <h2 class="font-semibold">Back from outside</h2>
    <p v-if="Number(data.open)" :class="{ 'text-bad': late }">{{ formatNumber(data.open) }} are still there{{ late ? ', and late' : '' }}.</p>
    <p v-else>Everything is back.</p>
    <UButton v-if="data.mayWork && Number(data.open)" icon="i-lucide-undo-2" @click="ask">Write down what came back</UButton>
    <div v-if="data.bills.length || (data.mayBill && Number(data.toBill))" class="space-y-2 border-t border-line pt-3">
      <p v-for="(b, i) in data.bills" :key="b.id"><RouterLink :to="`/r/accounting.bill/${b.id}`" class="link">Bill {{ i + 1 }}</RouterLink><span class="ml-1.5 text-quiet">{{ b.state === 'DONE' ? 'posted' : 'draft' }}</span></p>
      <UButton v-if="data.mayBill && Number(data.toBill)" color="neutral" variant="outline" icon="i-lucide-receipt" @click="bill">Enter the bill for {{ formatNumber(data.toBill) }}</UButton>
    </div>
    <ModalDialog v-if="asking" title="What came back" @close="asking = false">
      <form class="space-y-4" novalidate @submit.prevent="save">
        <div class="grid grid-cols-2 gap-4"><TextField v-model="v.good" label="Good" inputmode="decimal" :error="form.fields.value.good" /><TextField v-model="v.lost" label="Lost or bad" inputmode="decimal" placeholder="0" :error="form.fields.value.lost ?? form.fields.value.scrap" /></div>
        <p class="text-sm text-quiet">{{ formatNumber(data.open) }} are there. Write down a part if not all came back.</p>
        <template v-if="Number(v.lost) > 0">
          <FormField v-if="data.reasons.length" v-slot="x" label="What went wrong" :error="form.fields.value.reason"><select :id="x.id" v-model="v.reason" class="input"><option value="">Write it below</option><option v-for="r in data.reasons" :key="r.id" :value="r.id">{{ r.name }}</option></select></FormField>
          <TextField v-model="v.note" label="Note" maxlength="2000" :error="data.reasons.length ? undefined : form.fields.value.reason" />
        </template>
        <TextField v-if="record.values.price != null" v-model="v.price" label="Price for each good one" inputmode="decimal" :error="form.fields.value.price" />
        <LotsField v-if="track" v-model="v.lots" :tracking="data.tracking" :count="Number(v.good) || 0" :error="form.fields.value.lots" optional />
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Save</UButton>
      </form>
    </ModalDialog>
  </section>
</template>
