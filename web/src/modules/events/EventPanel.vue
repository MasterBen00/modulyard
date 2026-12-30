<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatMoment, formatMoney } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { many, type EventView } from './kit'

/** How the event sells, its address, its money, and what can be done with it. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const client = useQueryClient()
const router = useRouter()
const path = `/api/events/events/${props.record.id}`
const { data: e } = useQuery({ queryKey: ['side', 'events.event', props.record.id], queryFn: () => get<EventView>(path) })
const refresh = () => Promise.all(['record', 'list', 'side', 'events'].map((k) => client.invalidateQueries({ queryKey: [k] })))
const copy = () => attempt(() => navigator.clipboard.writeText(e.value!.address), 'Copied')
const doing = ref<'repeat' | 'letter' | null>(null)
const form = useForm()
const days = ref<string[]>([''])
const letter = ref({ subject: '', text: '' })
async function repeat() {
  let ids: string[] = []
  if (!(await form.submit(async () => { ids = (await post<{ ids: string[] }>(`${path}/repeat`, { days: days.value.filter(Boolean) })).ids }))) return
  doing.value = null
  toast(`${many(ids.length, 'new event')}, not on sale yet`)
  await refresh()
  if (ids.length === 1) await router.push(`/r/events.event/${ids[0]}`)
}
async function write() {
  let n = 0
  if (!(await form.submit(async () => { n = (await post<{ count: number }>(`${path}/letter`, letter.value)).count }))) return
  doing.value = null
  letter.value = { subject: '', text: '' }
  toast(`Sent to ${many(n, 'person', 'people')}`)
  await refresh()
}
const settling = ref(false)
async function settle() {
  settling.value = true
  // The server does some at a time.
  await attempt(async () => { while ((await post<{ count: number }>(`${path}/settle`)).count > 0); }, 'In the books')
  settling.value = false
  await refresh()
}
</script>

<template>
  <section v-if="e" class="panel space-y-4 p-4 text-sm" aria-label="Tickets">
    <div class="flex flex-wrap items-baseline justify-between gap-2"><h2 class="font-semibold">Tickets</h2><p>{{ e.card.sold }}{{ e.card.most === null ? '' : ` of ${e.card.most}` }} sold</p></div>
    <p v-if="!e.kinds.length" class="text-quiet">Write down at least one kind of ticket, then put the event on sale.</p>
    <ul v-else class="space-y-3"><li v-for="k in e.kinds" :key="k.id"><p class="flex justify-between gap-3"><span class="min-w-0 break-words">{{ k.name }}<span v-if="k.hidden" class="text-quiet">, only with a code</span></span><span class="shrink-0 tabular-nums">{{ Number(k.price) ? formatMoney(k.price) : 'Free' }}</span></p><p class="text-quiet">{{ k.sold }} sold{{ k.held ? `, ${k.held} kept` : '' }}{{ k.left === null ? '' : k.left ? `, ${k.left} left` : ', sold out' }}{{ k.closed ? `. ${k.closed}` : '' }}</p></li></ul>
    <p v-if="e.card.waiting" class="rounded-md bg-warning/10 p-2.5">{{ many(e.card.waiting, 'place') }} wanted on the waiting list</p>
    <div class="flex flex-wrap gap-2"><UButton v-if="e.canSell && e.card.state !== 'CANCELLED'" size="sm" icon="i-lucide-ticket" :to="`/events/desk/${record.id}`">Sell tickets</UButton><UButton v-if="e.canDoor && e.card.state !== 'CANCELLED'" size="sm" color="neutral" variant="outline" icon="i-lucide-door-open" :to="`/events/door/${record.id}`">Door</UButton><UButton v-if="can('events.event.create')" size="sm" color="neutral" variant="outline" icon="i-lucide-copy" @click="form.problem.value = ''; days = ['']; doing = 'repeat'">Repeat it</UButton><UButton v-if="e.canEdit && e.card.sold" size="sm" color="neutral" variant="outline" icon="i-lucide-mail" @click="form.problem.value = ''; doing = 'letter'">Write to guests</UButton></div>
    <div v-if="e.card.state === 'OPEN'" class="border-t border-line pt-3"><h3 class="font-medium">Its page</h3><p class="mt-1 flex flex-wrap gap-x-4 gap-y-1"><a :href="e.address" target="_blank" rel="noopener" class="link">Open</a><button type="button" class="link" @click="copy">Copy the address</button></p></div>
    <div v-if="e.letters.length" class="border-t border-line pt-3"><h3 class="font-medium">Sent to guests</h3><ul class="mt-1 space-y-1"><li v-for="l in e.letters" :key="l.at"><details><summary class="cursor-pointer">{{ l.subject }}<span class="text-quiet">, {{ formatMoment(l.at) }}, {{ many(l.people, 'person', 'people') }}</span></summary><p class="mt-1 whitespace-pre-line text-quiet">{{ l.text }}</p></details></li></ul></div>
  </section>
  <section v-if="e?.money" class="panel space-y-3 p-4 text-sm" aria-label="Money of this event"><h2 class="font-semibold">Money</h2>
    <dl class="space-y-1.5"><div class="flex justify-between gap-3"><dt>Tickets<span class="text-quiet">, {{ formatMoney(e.money.received) }} received</span></dt><dd class="tabular-nums">{{ formatMoney(e.money.tickets) }}</dd></div><div v-if="Number(e.money.income)" class="flex justify-between gap-3"><dt>Other income</dt><dd class="tabular-nums">{{ formatMoney(e.money.income) }}</dd></div><div class="flex justify-between gap-3"><dt>Costs<span class="text-quiet">, {{ formatMoney(e.money.planned) }} planned</span></dt><dd class="tabular-nums">{{ formatMoney(e.money.costs) }}</dd></div><div class="flex justify-between gap-3 border-t border-line pt-1.5 font-semibold"><dt>Result</dt><dd class="tabular-nums" :class="Number(e.money.result) < 0 && 'text-bad'">{{ formatMoney(e.money.result) }}</dd></div></dl>
    <template v-if="e.money.unbilled"><p class="text-quiet">{{ many(e.money.unbilled, 'booking') }} without an invoice in the books. Do this after the event, when nothing changes any more.</p><UButton size="sm" color="neutral" variant="outline" :loading="settling" @click="settle">Put the sales in the books</UButton></template>
  </section>
  <ModalDialog v-if="doing === 'repeat'" title="Repeat this event" @close="doing = null"><form class="space-y-4 text-sm" novalidate @submit.prevent="repeat"><p>The copies start at the same time of day, with the same kinds of tickets, programme and questions. Nothing is on sale before you say so.</p>
    <div class="space-y-2"><TextField v-for="(_, i) in days" :key="i" v-model="days[i]!" type="date" :label="`Day ${i + 1}`" /><button v-if="days.length < 60" type="button" class="link" @click="days.push('')">One more day</button></div>
    <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.fields.value.days ?? form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="form.busy.value" :disabled="!days.some(Boolean)">Make them</UButton></div></form></ModalDialog>
  <ModalDialog v-if="doing === 'letter'" title="Write to all guests" @close="doing = null"><form class="space-y-4 text-sm" novalidate @submit.prevent="write"><p>Everybody who bought tickets or was given one gets this mail once.</p><TextField v-model="letter.subject" label="Subject" required maxlength="200" :error="form.fields.value.subject" /><FormField v-slot="x" label="Text" required :error="form.fields.value.text"><textarea :id="x.id" v-model="letter.text" class="input min-h-40" maxlength="8000" /></FormField><p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">Send it</UButton></div></form></ModalDialog>
</template>
