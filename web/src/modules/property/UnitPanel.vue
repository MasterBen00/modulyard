<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, reactive, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatMoney, formatNumber } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { toast } from '../../core/ui/toast'
import { useForm } from '../../core/ui/form'

interface Lease { id: string; number: string; tenant: string; state: string; from: string; until: string | null; rent: string }
interface View {
  now: Lease | null; others: Lease[]; people: { id: string; name: string; role: string; people: number; phone: string | null }[]
  meters: { id: string; name: string; kind: string; measure: string; value: string; date: string }[]; repairs: { id: string; number: string; name: string; state: string }[]
  beds: { id: string; name: string; rent: string | null; tenant: string | null; until: string | null; taken: boolean }[]
}
const props = defineProps<{ type: RecordType; record: Rec }>()
const { data, error, refetch } = useQuery({ queryKey: computed(() => ['property', 'unit', props.record.id, props.record.version]), queryFn: () => get<View>(`/api/property/units/${props.record.id}`) })
const name = computed(() => props.record.values.name as string)
const start = (type: string, values: Record<string, unknown> = {}) => newWith(type, { unitId: props.record.id, ...values }, { unitId: name.value })
const roles: Record<string, string> = { TENANT: 'Tenant', OWNER: 'Owner', FAMILY: 'Family', STAFF: 'Staff' }
const kinds: Record<string, string> = { ELECTRICITY: 'Electricity', GAS: 'Gas', WATER: 'Water', HEAT: 'Heat' }
const states: Record<string, string> = { DRAFT: 'Draft', ACTIVE: 'Running', NOTICE: 'Notice given', ENDED: 'Ended' }
const adding = ref(false)
const more = reactive<{ count: number | ''; rent: number | '' }>({ count: 4, rent: '' })
const { busy, problem, fields, submit } = useForm()
const add = () => submit(async () => {
  await post(`/api/property/units/${props.record.id}/beds`, { count: more.count || null, rent: more.rent === '' ? null : more.rent })
  adding.value = false
  toast('Beds added')
  await refetch()
})
</script>

<template>
  <p v-if="error" role="alert" class="panel p-4 text-sm text-bad">{{ error.message }}</p>
  <section v-if="data?.beds.length" class="panel p-4 text-sm" aria-label="Beds">
    <div class="flex items-baseline justify-between gap-3"><h2 class="font-semibold">Beds</h2><span class="text-quiet">{{ data.beds.filter((b) => !b.taken).length }} of {{ data.beds.length }} free</span></div>
    <ul class="mt-2 divide-y divide-line border-y border-line"><li v-for="b in data.beds" :key="b.id" class="flex items-center justify-between gap-3 py-2">
      <span class="min-w-0"><RouterLink class="link break-words" :to="`/r/property.unit/${b.id}`">{{ b.name }}</RouterLink><span class="block text-xs text-quiet">{{ b.taken ? `${b.tenant ?? 'Taken'}${b.until ? `, until ${formatDate(b.until)}` : ''}` : 'Free' }}</span></span>
      <span v-if="b.rent" class="shrink-0 tabular-nums">{{ formatMoney(b.rent) }}</span></li></ul>
    <UButton v-if="can('property.unit.create') && !record.archived" class="mt-3" color="neutral" variant="outline" icon="i-lucide-bed-single" @click="adding = true">Add beds</UButton>
  </section>
  <section v-else-if="data && record.values.kind !== 'SHARED'" class="panel p-4 text-sm" aria-label="Who has it">
    <h2 class="font-semibold">Who has it</h2>
    <p v-if="data.now" class="mt-2"><RouterLink class="link" :to="`/r/property.lease/${data.now.id}`">{{ data.now.tenant }}</RouterLink> <span class="text-quiet">since {{ formatDate(data.now.from) }}{{ data.now.until ? `, until ${formatDate(data.now.until)}` : ', without an end' }}, {{ formatMoney(data.now.rent) }}</span></p>
    <p v-else class="mt-2 flex items-center gap-1.5"><UIcon name="i-lucide-door-open" class="size-4 text-brand" />Empty now</p>
    <ul v-if="data.others.length" class="mt-3 divide-y divide-line border-y border-line"><li v-for="l in data.others" :key="l.id" class="flex justify-between gap-3 py-2"><span><RouterLink class="link" :to="`/r/property.lease/${l.id}`">{{ l.tenant }}</RouterLink> <span class="block text-xs text-quiet">{{ formatDate(l.from) }}{{ l.until ? ` to ${formatDate(l.until)}` : '' }}</span></span><span class="shrink-0 text-quiet">{{ states[l.state] }}</span></li></ul>
    <div v-if="data.people.length" class="mt-4"><h3 class="font-medium">People</h3><ul class="mt-1 space-y-1"><li v-for="p in data.people" :key="p.id" class="flex justify-between gap-3"><span><RouterLink class="link" :to="`/r/property.resident/${p.id}`">{{ p.name }}</RouterLink><span v-if="p.people > 1" class="text-quiet">, {{ p.people }} people</span></span><span class="shrink-0 text-quiet">{{ roles[p.role] }}</span></li></ul></div>
    <div v-if="!record.archived" class="mt-3 flex flex-wrap gap-2">
      <UButton v-if="can('property.lease.create')" color="neutral" variant="outline" icon="i-lucide-file-signature" :to="start('property.lease', { rent: record.values.rent })">New lease</UButton>
      <UButton v-if="can('property.resident.create')" color="neutral" variant="outline" icon="i-lucide-user-plus" :to="start('property.resident')">Add a person</UButton>
      <UButton v-if="can('property.unit.create') && !data.now && record.values.kind === 'HOME'" color="neutral" variant="outline" icon="i-lucide-bed-single" @click="adding = true">Let it by the bed</UButton>
    </div>
  </section>
  <section v-if="data" class="panel p-4 text-sm" aria-label="Repairs and meters">
    <h2 class="font-semibold">Repairs and meters</h2>
    <ul v-if="data.repairs.length" class="mt-2 space-y-1"><li v-for="r in data.repairs" :key="r.id" class="flex justify-between gap-3"><RouterLink class="link min-w-0" :to="`/r/property.repair/${r.id}`">{{ r.name }}</RouterLink><span class="shrink-0 text-quiet">{{ r.number }}</span></li></ul>
    <p v-else class="mt-2 text-quiet">No open repairs.</p>
    <ul v-if="data.meters.length" class="mt-3 divide-y divide-line border-y border-line"><li v-for="m in data.meters" :key="m.id" class="flex items-center justify-between gap-3 py-2"><span><RouterLink class="link" :to="`/r/property.meter/${m.id}`">{{ kinds[m.kind] }}, {{ m.name }}</RouterLink><span class="block text-xs text-quiet">{{ formatNumber(m.value) }} {{ m.measure }} on {{ formatDate(m.date) }}</span></span><RouterLink v-if="can('property.reading.create')" class="link shrink-0" :to="newWith('property.reading', { meterId: m.id }, { meterId: m.name })" :aria-label="`Read ${m.name}`">Read</RouterLink></li></ul>
    <div class="mt-3"><UButton v-if="can('property.repair.create') && !record.archived" color="neutral" variant="outline" icon="i-lucide-wrench" :to="start('property.repair', { contactId: undefined })">Report a repair</UButton></div>
  </section>
  <ModalDialog v-if="adding" title="Add beds" @close="adding = false">
    <form class="space-y-4" @submit.prevent="add">
      <p class="text-sm text-quiet">Each bed gets its own lease. The room is not let as a whole then.</p>
      <FormField v-slot="x" label="How many" :error="fields.count"><input :id="x.id" v-model="more.count" type="number" min="1" max="50" class="input w-full" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <FormField v-slot="x" label="Usual rent of one bed" :error="fields.rent"><input :id="x.id" v-model="more.rent" type="number" min="0" step="any" class="input w-full" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <p v-if="problem" role="alert" class="text-sm text-bad">{{ problem }}</p>
      <div class="flex justify-end gap-2"><UButton color="neutral" variant="outline" @click="adding = false">Cancel</UButton><UButton type="submit" :loading="busy">Add</UButton></div>
    </form>
  </ModalDialog>
</template>
