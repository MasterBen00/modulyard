<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { post } from '../../core/api'
import { formatDate, formatMoment, formatMoney, formatNumber, today } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can, me } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import PageAddress from './PageAddress.vue'
import { many, percent, sections, type EstimateLine } from './kit'

/** Beside an estimate: what each part brings, rates from the price book, the answer of the client, and the start of the project. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
const router = useRouter()
const path = `/api/construction/estimates/${props.record.id}`
const v = computed(() => props.record.values)
const state = computed(() => String(v.value.state))
const money = can('construction.money.see')
const parts = computed(() => sections((v.value.lines ?? []) as EstimateLine[]))
const left = computed(() => Number(v.value.total ?? 0) - Number(v.value.cost ?? 0))
const refresh = () => Promise.all(['record', 'list', 'side'].map((k) => client.invalidateQueries({ queryKey: [k] })))
const form = useForm()
const dialog = ref<'' | 'yes' | 'no' | 'start' | 'rates'>('')
const by = ref('')
const why = ref('')
const begin = reactive({ startsOn: today(), endsOn: '', billing: 'MEASURED' })
const show = (d: typeof dialog.value) => { form.problem.value = ''; form.fields.value = {}; by.value = props.record.labels.contactId ?? ''; why.value = ''; dialog.value = d }
const send = async (work: () => Promise<unknown>, done: string) => { if (await form.submit(work)) { dialog.value = ''; toast(done); await refresh() } }
async function start() { let id = ''; if (await form.submit(async () => { id = (await post<{ id: string }>(`${path}/start`, { ...begin, startsOn: begin.startsOn || null, endsOn: begin.endsOn || null, managerId: me.value?.userId })).id })) { dialog.value = ''; await refresh(); await router.push(`/construction/site/${id}`) } }
async function copy() { let id = ''; if (await attempt(async () => { id = (await post<{ id: string }>(`${path}/copy`)).id }, 'This is the copy. Change it and send it.')) { await refresh(); await router.push(`/r/construction.estimate/${id}`) } }

const search = ref('')
const amounts = reactive<Record<string, string>>({})
const { data: rates } = useQuery({ queryKey: ['construction', 'rates'], queryFn: () => post<{ rows: Rec[] }>('/api/records/construction.rate/find', { sort: 'code', size: 200 }), enabled: computed(() => dialog.value === 'rates') })
const shown = computed(() => (rates.value?.rows ?? []).filter((r) => `${r.values.code} ${r.values.name} ${r.values.section ?? ''}`.toLowerCase().includes(search.value.trim().toLowerCase())))
const chosen = computed(() => Object.entries(amounts).filter(([, q]) => Number(q) > 0))
const add = () => send(async () => { await post(`${path}/add`, chosen.value.map(([rateId, q]) => ({ rateId, quantity: Number(q), section: rates.value?.rows.find((r) => r.id === rateId)?.values.section ?? null }))); for (const k of Object.keys(amounts)) delete amounts[k] }, 'Added to the estimate')
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="The price">
    <h2 class="font-semibold">{{ { DRAFT: 'You work out the price', SENT: 'The client has it', WON: 'The client said yes', LOST: 'The client said no' }[state] }}</h2>
    <p v-if="state === 'SENT' && v.sentAt" class="text-quiet">Sent {{ formatMoment(v.sentAt as string) }}{{ v.validUntil ? `, valid until ${formatDate(v.validUntil as string)}` : '' }}</p>
    <p v-if="v.answeredAt" class="text-quiet">{{ v.answeredBy }}, {{ formatMoment(v.answeredAt as string) }}<template v-if="v.lostWhy">. {{ v.lostWhy }}</template></p>
    <table v-if="parts.length" class="w-full"><thead class="sr-only"><tr><th>Part</th><th>Price</th></tr></thead><tbody class="divide-y divide-line"><tr v-for="p in parts" :key="p.name"><td class="py-1.5 pr-2">{{ p.name }}<span v-if="p.extras" class="block text-xs text-quiet">and {{ formatMoney(p.extras) }} of extras</span></td><td class="py-1.5 text-right tabular-nums">{{ formatMoney(p.price) }}</td></tr></tbody><tfoot><tr class="border-t border-line font-semibold"><td class="py-1.5">Together, without tax</td><td class="py-1.5 text-right tabular-nums">{{ formatMoney(v.total as string) }}</td></tr></tfoot></table>
    <dl v-if="money && Number(v.total)" class="space-y-1 rounded-md bg-canvas p-3"><div class="flex justify-between gap-3"><dt class="text-quiet">Expected cost</dt><dd class="tabular-nums">{{ formatMoney(v.cost as string) }}</dd></div><div class="flex justify-between gap-3"><dt class="text-quiet">Left above the cost</dt><dd class="font-medium tabular-nums" :class="left < 0 && 'text-bad'">{{ formatMoney(left) }}, {{ percent(left, v.total as string) }}%</dd></div><div v-if="Number(v.hours)" class="flex justify-between gap-3"><dt class="text-quiet">Work</dt><dd class="tabular-nums">{{ formatNumber(v.hours as string, 0) }} hours</dd></div></dl>
    <div v-if="type.canEdit && !record.archived" class="flex flex-wrap gap-2">
      <UButton v-if="state === 'DRAFT'" size="sm" color="neutral" variant="outline" icon="i-lucide-book-open-text" @click="show('rates')">Add from the price book</UButton>
      <template v-if="state === 'DRAFT' || state === 'SENT'"><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-thumbs-up" @click="show('yes')">Client said yes</UButton><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-thumbs-down" @click="show('no')">Client said no</UButton></template>
      <UButton v-if="state === 'WON' && !v.projectId && can('projects.project.create')" size="sm" icon="i-lucide-play" @click="show('start')">Start the project</UButton>
      <UButton v-if="v.projectId" size="sm" icon="i-lucide-construction" :to="`/construction/site/${v.projectId}`">Open the site</UButton>
      <UButton v-if="type.canCreate" size="sm" color="neutral" variant="ghost" icon="i-lucide-copy" @click="copy">Make a copy</UButton>
    </div>
    <PageAddress v-if="v.sentAt" kind="estimate" :id="record.id" :can-edit="type.canEdit" />
  </section>

  <ModalDialog v-if="dialog === 'yes' || dialog === 'no'" :title="dialog === 'yes' ? 'The client said yes' : 'The client said no'" @close="dialog = ''">
    <form class="space-y-4 text-sm" novalidate @submit.prevent="send(() => post(`${path}/${dialog}`, { by, why }), 'Written down')"><TextField v-model="by" label="Who said it?" required maxlength="200" :error="form.fields.value.by" /><TextField v-if="dialog === 'no'" v-model="why" label="Why?" help="It helps you to see later why work was lost." maxlength="2000" /><p v-if="form.problem.value && !form.fields.value.by" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">Save</UButton></div></form>
  </ModalDialog>
  <ModalDialog v-if="dialog === 'start'" title="Start the project" @close="dialog = ''">
    <form class="space-y-4 text-sm" novalidate @submit.prevent="start"><p class="text-quiet">A project is made with all of this work in it, so you can measure it, bill it and buy for it.</p>
      <div class="grid grid-cols-2 gap-3"><TextField v-model="begin.startsOn" type="date" label="Begins" :error="form.fields.value.startsOn" /><TextField v-model="begin.endsOn" type="date" label="Has to be ready" :error="form.fields.value.endsOn" /></div>
      <FormField v-slot="x" label="The client pays" :error="form.fields.value.billing"><select :id="x.id" v-model="begin.billing" class="input"><option value="MEASURED">for the work that was measured</option><option value="FIXED">one fixed price</option></select></FormField>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">Start</UButton></div></form>
  </ModalDialog>
  <ModalDialog v-if="dialog === 'rates'" title="Price book" wide @close="dialog = ''">
    <form class="space-y-4 text-sm" novalidate @submit.prevent="add"><input v-model="search" type="search" class="input" aria-label="Find a rate" placeholder="Find a rate, such as wall">
      <USkeleton v-if="!rates" class="h-48" aria-label="Loading" /><p v-else-if="!rates.rows.length" class="text-quiet">Your price book is empty. Add rates under Rates of work, or the usual ones in the settings of construction.</p>
      <ul v-else class="max-h-96 divide-y divide-line overflow-y-auto rounded-md border border-line"><li v-for="r in shown" :key="r.id" class="flex items-center justify-between gap-3 px-3 py-2"><span class="min-w-0"><span class="font-medium">{{ r.values.name }}</span><span class="block text-xs text-quiet">{{ [r.values.code, r.values.section, money && r.values.cost ? `costs ${formatMoney(r.values.cost as string)} for each ${r.values.unit}` : ''].filter(Boolean).join(', ') }}</span></span><span class="flex shrink-0 items-center gap-2"><input v-model="amounts[r.id]" inputmode="decimal" class="input w-24 text-right" :aria-label="`Quantity of ${r.values.name}`"><span class="w-12 text-quiet">{{ r.values.unit }}</span></span></li></ul>
      <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :disabled="!chosen.length" :loading="form.busy.value">{{ chosen.length ? `Add ${many(chosen.length, 'rate')}` : 'Add' }}</UButton></div></form>
  </ModalDialog>
</template>
