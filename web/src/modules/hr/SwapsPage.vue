<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, today } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { useRefresh } from './hr'

interface Offer { id: string; day: string; shift: string; from: string | null; department: string | null; taker: string | null; note: string | null; state: string; why: string | null; mine: boolean }
interface Swaps { shifts: { day: string; shift: string; offered: boolean }[]; offers: Offer[]; mine: Offer[]; decide: Offer[]; canOpen: boolean; kinds: { id: string; name: string }[]; departments: { id: string; name: string }[] }
const { data, error } = useQuery({ queryKey: ['hr', 'swaps'], queryFn: () => get<Swaps>('/api/hr/swaps') })
const refresh = useRefresh()
const form = useForm()
const busy = ref('')
const giving = ref<{ day: string; note: string } | null>(null)
const opening = ref<{ day: string; shiftId: string; departmentId: string | null; people: string; note: string } | null>(null)
async function act(id: string, what: 'take' | 'drop' | 'decide', said: string, body: object = {}) {
  busy.value = id
  await attempt(() => post(`/api/hr/swaps/${id}/${what}`, body), said)
  busy.value = ''
  await refresh()
}
async function give() {
  if (!(await form.submit(() => post('/api/hr/swaps/give', giving.value!)))) return
  toast('Offered to your colleagues')
  giving.value = null
  await refresh()
}
async function open() {
  if (!(await form.submit(() => post('/api/hr/swaps/open', { ...opening.value, people: Number(opening.value!.people) || null })))) return
  toast('Your people can take it now')
  opening.value = null
  await refresh()
}
const about = (o: Offer) => [o.shift, o.from ? `from ${o.from}` : 'open shift', o.department].filter(Boolean).join(', ')
</script>

<template>
  <PageHeader title="Shifts to give and take">
    <UButton v-if="data?.canOpen" icon="i-lucide-plus" @click="opening = { day: today(), shiftId: data.kinds[0]?.id ?? '', departmentId: null, people: '1', note: '' }">Open shift</UButton>
  </PageHeader>
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-72 rounded-xl" aria-label="Loading" />
  <div v-else class="grid grid-cols-1 items-start gap-6 text-sm xl:grid-cols-2">
    <section v-if="data.decide.length" class="panel min-w-0 xl:col-span-2" aria-label="Waiting for you">
      <h2 class="border-b border-line px-5 py-3 text-base font-semibold">Waiting for you</h2>
      <ul class="divide-y divide-line"><li v-for="o in data.decide" :key="o.id" class="flex flex-wrap items-center justify-between gap-3 px-5 py-3">
        <span class="min-w-0"><span class="block font-medium">{{ o.taker }} wants to work on {{ formatDate(o.day) }}</span><span class="block text-quiet">{{ about(o) }}</span></span>
        <span class="flex gap-2"><UButton size="sm" :loading="busy === o.id" @click="act(o.id, 'decide', 'Agreed, and the plan is changed', { yes: true })">Agree</UButton><UButton size="sm" color="neutral" variant="outline" :disabled="busy === o.id" @click="act(o.id, 'decide', 'Refused. The shift is open again', { yes: false })">Refuse</UButton></span>
      </li></ul>
    </section>
    <section class="panel min-w-0" aria-label="Shifts you can take">
      <h2 class="border-b border-line px-5 py-3 text-base font-semibold">Shifts you can take</h2>
      <p v-if="!data.offers.length" class="p-5 text-quiet">Nobody gives a shift away right now.</p>
      <ul v-else class="divide-y divide-line"><li v-for="o in data.offers" :key="o.id" class="flex flex-wrap items-center justify-between gap-3 px-5 py-3">
        <span class="min-w-0"><span class="block font-medium">{{ formatDate(o.day) }}</span><span class="block text-quiet">{{ about(o) }}</span><span v-if="o.note" class="block break-words">{{ o.note }}</span></span>
        <span v-if="o.why" class="text-quiet">{{ o.why }}</span><UButton v-else size="sm" :loading="busy === o.id" @click="act(o.id, 'take', 'Taken. A manager has to agree')">Take it</UButton>
      </li></ul>
    </section>
    <section v-if="data.mine.length" class="panel min-w-0" aria-label="Offered or taken by you">
      <h2 class="border-b border-line px-5 py-3 text-base font-semibold">Offered or taken by you</h2>
      <ul class="divide-y divide-line"><li v-for="o in data.mine" :key="o.id" class="flex flex-wrap items-center justify-between gap-3 px-5 py-3">
        <span class="min-w-0"><span class="block font-medium">{{ formatDate(o.day) }}</span><span class="block text-quiet">{{ about(o) }}</span><span class="block">{{ o.state === 'OPEN' ? 'Nobody took it yet' : `${o.taker} takes it when a manager agrees` }}</span></span>
        <UButton size="sm" color="neutral" variant="outline" :loading="busy === o.id" @click="act(o.id, 'drop', 'Taken back')">Take back</UButton>
      </li></ul>
    </section>
    <section class="panel min-w-0" aria-label="My shifts">
      <h2 class="border-b border-line px-5 py-3 text-base font-semibold">My shifts, next 6 weeks</h2>
      <p v-if="!data.shifts.length" class="p-5 text-quiet">You have no planned shifts.</p>
      <ul v-else class="max-h-120 divide-y divide-line overflow-y-auto"><li v-for="s in data.shifts" :key="s.day" class="flex items-center justify-between gap-3 px-5 py-2.5">
        <span><span class="block font-medium">{{ formatDate(s.day) }}</span><span class="block text-quiet">{{ s.shift }}</span></span>
        <span v-if="s.offered" class="text-quiet">Offered</span><UButton v-else size="sm" color="neutral" variant="outline" :aria-label="`Give away ${formatDate(s.day)}`" @click="giving = { day: s.day, note: '' }">Give away</UButton>
      </li></ul>
    </section>
  </div>
  <ModalDialog v-if="giving" :title="`Give away ${formatDate(giving.day)}`" @close="giving = null">
    <form class="space-y-4" novalidate @submit.prevent="give">
      <p class="text-sm text-quiet">The shift stays yours until a colleague takes it and a manager agrees.</p>
      <TextField v-model="giving.note" label="Note for your colleagues" />
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Offer it</UButton>
    </form>
  </ModalDialog>
  <ModalDialog v-if="opening && data" title="Open shift" @close="opening = null">
    <form class="space-y-4" novalidate @submit.prevent="open">
      <TextField v-model="opening.day" label="Day" type="date" :min="today()" :error="form.fields.value.day" />
      <FormField v-slot="x" label="Shift" :error="form.fields.value.shiftId"><select :id="x.id" v-model="opening.shiftId" class="input"><option v-for="k in data.kinds" :key="k.id" :value="k.id">{{ k.name }}</option></select></FormField>
      <FormField v-slot="x" label="For" :error="form.fields.value.departmentId"><select :id="x.id" v-model="opening.departmentId" class="input"><option :value="null">Everybody</option><option v-for="k in data.departments" :key="k.id" :value="k.id">{{ k.name }}</option></select></FormField>
      <TextField v-model="opening.people" label="How many people" inputmode="numeric" :error="form.fields.value.people" />
      <TextField v-model="opening.note" label="Note" />
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Offer it</UButton>
    </form>
  </ModalDialog>
</template>
