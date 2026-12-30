<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, post, put, remove } from '../../core/api'
import { formatMoment, formatNumber, today } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'

/** What was sold on a marketplace, how the stock there compares with ours, and how both are kept the same. */
interface View { ready: boolean; on: boolean; contact: string | null; contactName: string | null; warehouse: string | null; placeType: string | null; stock: boolean; since: string | null; heardAt: string | null; problem: string | null }
interface Level { code: string; title: string; there: number; here: number | null; item: string | null; itemName: string | null }
interface Row { id: string; values: Record<string, string | null>; labels?: Record<string, string> }
const client = useQueryClient()
const refresh = () => client.invalidateQueries({ queryKey: ['marketplace'] })
const { data: v, error } = useQuery({ queryKey: ['marketplace', 'view'], queryFn: () => get<View>('/api/sales/marketplace'), refetchInterval: 30_000 })
const { data: orders } = useQuery({ queryKey: ['marketplace', 'orders'], queryFn: () => post<{ rows: Row[] }>('/api/records/sales.market_order/find', { page: 0, size: 50, sort: '-createdAt' }), refetchInterval: 30_000 })
const STATES: Record<string, [string, 'success' | 'error' | 'neutral' | 'info']> = { WAITING: ['Waiting', 'neutral'], PLACED: ['Order made', 'info'], SENT: ['Sent', 'success'], CANCELLED: ['Cancelled', 'neutral'], FAILED: ['Needs a look', 'error'] }

const manage = can('sales.settings.manage')
const editing = ref(false)
const form = useForm()
const f = ref({ contact: null as string | null, warehouse: null as string | null, stock: true, since: today() })
watch(v, (d) => { if (d && !editing.value) f.value = { contact: d.contact, warehouse: d.warehouse, stock: d.stock, since: d.since ?? today() } }, { immediate: true })
async function save() {
  if (!(await form.submit(() => put('/api/sales/marketplace', { ...f.value, since: f.value.since || null })))) return
  editing.value = false
  toast('Saved. We look for orders now, and then every quarter of an hour.')
  await refresh()
}
const stopping = ref(false)
async function stop() { if (await attempt(() => remove('/api/sales/marketplace'), 'Switched off')) { stopping.value = false; editing.value = false; await refresh() } }
async function look() { if (await attempt(() => post('/api/sales/marketplace/now'), 'We are looking. New orders show up here in a moment.')) setTimeout(() => void refresh(), 4000) }

const comparing = ref(false)
const { data: levels, error: noLevels, isFetching } = useQuery({ queryKey: ['marketplace', 'stock'], queryFn: () => get<Level[]>('/api/sales/marketplace/stock'), enabled: computed(() => comparing.value && !!v.value?.ready), retry: false, refetchOnWindowFocus: false })
const naming = ref<Level | null>(null)
const item = ref<string | null>(null)
const nameForm = useForm()
const name = (l: Level) => { item.value = null; nameForm.fields.value = {}; naming.value = l }
async function named() { if (await nameForm.submit(() => post('/api/records/sales.market_item', { code: naming.value!.code, itemId: item.value }))) { naming.value = null; toast('Saved'); await refresh() } }
const shade = (l: Level) => (l.here === null ? '' : l.here === l.there ? 'text-success' : 'text-warning')
</script>

<template>
  <PageHeader title="Marketplace" note="What you sell on eBay becomes an order here. Your free stock goes back there, and so does the number of the parcel.">
    <template v-if="v?.on"><UButton color="neutral" variant="outline" to="/r/sales.market_item">Codes</UButton><UButton v-if="v.ready && can('sales.order.create')" color="neutral" variant="outline" icon="i-lucide-refresh-cw" @click="look">Look now</UButton></template>
  </PageHeader>
  <p v-if="error && !v" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!v" class="h-40 w-full max-w-4xl rounded-xl" aria-label="Loading" />
  <div v-else class="max-w-4xl space-y-4 text-sm">
    <p v-if="!v.ready" class="panel p-4">No marketplace is connected yet. <RouterLink v-if="can('platform.connections.manage')" to="/settings/connections" class="link">Connect eBay</RouterLink><template v-else>Ask the owner of the company to connect eBay.</template></p>
    <section class="panel space-y-4 p-4 sm:p-5" aria-label="How it works">
      <template v-if="v.on && !editing"><div class="flex flex-wrap items-start justify-between gap-3"><div class="min-w-0"><h2 class="font-semibold">Orders come in for {{ v.contactName }}</h2><p class="text-quiet">{{ v.heardAt ? `Looked last ${formatMoment(v.heardAt)}` : 'We have not looked yet' }}. {{ v.stock ? 'Stock is kept the same on both sides.' : 'Stock there is not changed.' }}</p><p v-if="v.problem" role="alert" class="mt-1 break-words text-bad">{{ v.problem }}</p></div><UButton v-if="manage" size="sm" color="neutral" variant="outline" @click="editing = true">Change</UButton></div></template>
      <p v-else-if="!manage">Orders from the marketplace are switched off.</p>
      <form v-else class="space-y-4" novalidate aria-label="Settings" @submit.prevent="save"><h2 class="font-semibold">{{ v.on ? 'Change how it works' : 'Take orders from the marketplace' }}</h2>
        <div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><FormField v-slot="x" label="Customer for these orders" required help="One contact, such as eBay buyers. The name and address of the buyer go on each order." :error="form.fields.value.contact"><LinkInput :id="x.id" v-model="f.contact" link-to="contacts.contact" :label="v.contactName ?? undefined" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
          <TextField v-model="f.since" type="date" label="Orders since" required :max="today()" help="Older ones stay where they are." :error="form.fields.value.since" />
          <FormField v-if="v.placeType" v-slot="x" label="Sent from" help="Empty means every place." :error="form.fields.value.warehouse"><LinkInput :id="x.id" v-model="f.warehouse" :link-to="v.placeType" :invalid="x.invalid" :describedby="x.describedby" /></FormField></div>
        <label v-if="v.placeType" class="flex items-start gap-2"><input v-model="f.stock" type="checkbox" class="mt-0.5"><span>Write our free stock into the marketplace<span class="block text-quiet">This changes the numbers there. Compare them below first.</span></span></label>
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <div class="flex flex-wrap gap-2"><UButton type="submit" :loading="form.busy.value">{{ v.on ? 'Save' : 'Switch it on' }}</UButton><template v-if="v.on"><UButton color="neutral" variant="ghost" @click="editing = false">Cancel</UButton><UButton color="error" variant="ghost" class="ml-auto" @click="stopping = true">Switch it off</UButton></template></div></form>
    </section>
    <section v-if="v.on || orders?.rows.length" class="panel" aria-label="Orders"><h2 class="px-4 pt-4 font-semibold">Orders</h2><p v-if="!orders?.rows.length" class="p-4 text-quiet">Nothing was sold since then.</p>
      <ul v-else class="divide-y divide-line"><li v-for="o in orders.rows" :key="o.id" class="flex flex-wrap items-start gap-x-4 gap-y-1 px-4 py-3"><div class="min-w-0 flex-1 basis-56"><RouterLink :to="`/r/sales.market_order/${o.id}`" class="font-medium break-words text-brand hover:underline">{{ o.values.buyer || o.values.number }}</RouterLink><p class="text-quiet">{{ [o.values.number, o.values.orderedAt && formatMoment(o.values.orderedAt)].filter(Boolean).join(', ') }}</p><p v-if="o.values.problem" class="break-words" :class="o.values.state === 'FAILED' ? 'text-bad' : 'text-warning'">{{ o.values.problem }}</p></div>
        <div class="text-right"><p class="tabular-nums">{{ formatNumber(o.values.total, 2) }} {{ o.values.currency }}</p><RouterLink v-if="o.values.orderId" :to="`/r/sales.order/${o.values.orderId}`" class="link">{{ o.labels?.orderId }}</RouterLink></div><UBadge :color="STATES[o.values.state!]![1]" variant="outline" class="rounded-full bg-panel">{{ STATES[o.values.state!]![0] }}</UBadge></li></ul></section>
    <section v-if="v.ready" class="panel space-y-3 p-4 sm:p-5" aria-label="Stock on both sides"><h2 class="font-semibold">Stock on both sides</h2>
      <UButton v-if="!comparing" color="neutral" variant="outline" @click="comparing = true">Compare now</UButton><p v-else-if="noLevels" role="alert" class="text-bad">{{ noLevels.message }}</p><USkeleton v-else-if="!levels" class="h-24 w-full" aria-label="Loading" /><p v-else-if="!levels.length" class="text-quiet">The marketplace gave no items. eBay shows only listings that were made with its Inventory way, not old ones made by hand.</p>
      <div v-else class="overflow-x-auto" :aria-busy="isFetching"><table class="w-full"><thead><tr class="border-b border-line text-left text-quiet"><th class="py-2 pr-3 font-normal">Code there</th><th class="py-2 pr-3 font-normal">Our item</th><th class="py-2 pr-3 text-right font-normal">There</th><th class="py-2 text-right font-normal">Here</th></tr></thead><tbody class="divide-y divide-line"><tr v-for="l in levels" :key="l.code"><td class="py-2 pr-3 break-words">{{ l.code }}<span class="block text-quiet">{{ l.title }}</span></td><td class="py-2 pr-3 break-words"><RouterLink v-if="l.item" :to="`/r/catalogue.item/${l.item}`" class="link">{{ l.itemName }}</RouterLink><button v-else-if="can('sales.market_item.create')" type="button" class="link" :aria-label="`Choose our item for ${l.code}`" @click="name(l)">Choose</button><span v-else class="text-quiet">Not known</span></td><td class="py-2 pr-3 text-right tabular-nums">{{ l.there }}</td><td class="py-2 text-right tabular-nums" :class="shade(l)">{{ l.here ?? '–' }}</td></tr></tbody></table></div></section>
    <ModalDialog v-if="naming" :title="`Which item is ${naming.code}?`" @close="naming = null"><form class="space-y-4 text-sm" novalidate @submit.prevent="named"><p class="text-quiet">{{ naming.title }}</p><FormField v-slot="x" label="Our item" required :error="nameForm.fields.value.itemId ?? nameForm.fields.value.code"><LinkInput :id="x.id" v-model="item" link-to="catalogue.item" :invalid="x.invalid" :describedby="x.describedby" /></FormField><p v-if="nameForm.problem.value && !Object.keys(nameForm.fields.value).length" role="alert" class="text-bad">{{ nameForm.problem.value }}</p><div class="flex justify-end gap-2"><UButton color="neutral" variant="ghost" @click="naming = null">Cancel</UButton><UButton type="submit" :loading="nameForm.busy.value">Save</UButton></div></form></ModalDialog>
    <ModalDialog v-if="stopping" title="Switch it off?" @close="stopping = false"><div class="space-y-4 text-sm"><p>New orders do not come in any more, and stock is not sent. What is here stays.</p><div class="flex justify-end gap-2"><UButton color="neutral" variant="ghost" @click="stopping = false">Cancel</UButton><UButton color="error" @click="stop">Switch it off</UButton></div></div></ModalDialog>
  </div>
</template>
