<script setup lang="ts">
import { keepPreviousData, useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post, remove as del } from '../../../core/api'
import { useChooseCompany } from '../../../core/choose'
import { formatMoment, formatNumber, currencyDecimals, today } from '../../../core/format'
import { me } from '../../../core/session'
import FormField from '../../../core/ui/FormField.vue'
import ModalDialog from '../../../core/ui/ModalDialog.vue'
import PageHeader from '../../../core/ui/PageHeader.vue'
import TextField from '../../../core/ui/TextField.vue'
import { useForm } from '../../../core/ui/form'
import { attempt, toast } from '../../../core/ui/toast'
import { difference, differs, type Line } from './trials'

interface Copy { id: string; name: string; madeAt: string }
const client = useQueryClient()
const choose = useChooseCompany()
const form = useForm()
const { data, error } = useQuery({ queryKey: ['trials'], queryFn: () => get<Copy[]>('/api/trials') })
const making = ref(false)
const name = ref('')
const removing = ref<Copy | null>(null)
const busy = ref(false)
const looking = ref('')
const from = ref(`${today().slice(0, 7)}-01`)
const to = ref(today())
const all = ref(false)
const compared = useQuery({
  queryKey: computed(() => ['trials', looking.value, from.value, to.value]), queryFn: () => get<Line[]>(`/api/trials/${looking.value}/compare?from=${from.value}&to=${to.value}`),
  enabled: computed(() => !!looking.value && !!from.value && !!to.value), placeholderData: keepPreviousData,
})
const lines = computed(() => (compared.data.value ?? []).filter((l) => all.value || differs(l)))
const shown = (line: Line, value: string | number | null) => value === null ? 'Not known' : formatNumber(value, line.kind === 'MONEY' ? currencyDecimals() : line.kind === 'WHOLE_NUMBER' ? 0 : undefined)
const change = (line: Line) => {
  const d = difference(line)
  return d && { text: d.amount === 0 ? 'The same' : `${d.amount > 0 ? '+' : ''}${shown(line, d.amount)}`, look: d.good === null ? 'text-quiet' : d.good ? 'text-success' : 'text-bad', word: d.good === null ? '' : d.good ? 'better' : 'worse' }
}
async function make() {
  if (!(await form.submit(() => post('/api/trials', { name: name.value })))) return
  making.value = false
  toast('The copy is ready')
  await client.invalidateQueries({ queryKey: ['trials'] })
}
async function remove() {
  busy.value = true
  const id = removing.value!.id
  if (await attempt(() => del(`/api/trials/${id}`).then(() => true))) {
    if (looking.value === id) looking.value = ''
    removing.value = null
    toast('The copy is gone')
    await client.invalidateQueries({ queryKey: ['trials'] })
  }
  busy.value = false
}
function start() {
  name.value = `${me.value?.company?.name ?? ''}: what if`
  making.value = true
}
</script>

<template>
  <PageHeader title="What if" note="Try prices, staffing or stock plans in a copy of your company. The real company never changes."><UButton v-if="!me?.trialOf" icon="i-lucide-copy-plus" :disabled="(data?.length ?? 0) >= 3" @click="start">Make a copy</UButton></PageHeader>
  <div v-if="me?.trialOf" class="panel max-w-3xl space-y-3 p-5 text-sm">
    <p>You are in a copy now. Go back to compare it with the real company.</p>
    <UButton @click="choose(me.trialOf.id, '/settings/what-if')">Back to {{ me.trialOf.name }}</UButton>
  </div>
  <p v-else-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <UEmpty v-else-if="data?.length === 0" icon="i-lucide-flask-conical" title="No copies yet" description="Make a copy, change what you like in it, and then see side by side what it does to your figures." class="max-w-3xl" />
  <template v-else-if="data">
    <ul class="panel max-w-3xl divide-y divide-line text-sm">
      <li v-for="c in data" :key="c.id" class="flex flex-wrap items-center gap-3 px-4 py-3">
        <span class="min-w-0 flex-1"><span class="font-medium">{{ c.name }}</span><span class="block text-quiet">Made {{ formatMoment(c.madeAt) }}</span></span>
        <UButton size="sm" @click="choose(c.id)">Open</UButton>
        <UButton size="sm" color="neutral" variant="outline" :aria-pressed="looking === c.id" @click="looking = looking === c.id ? '' : c.id">Compare</UButton>
        <UButton size="sm" color="neutral" variant="ghost" icon="i-lucide-trash-2" :aria-label="`Remove ${c.name}`" @click="removing = c" />
      </li>
    </ul>
    <section v-if="looking" class="panel mt-6 p-5 text-sm" aria-label="Side by side">
      <h2 class="font-semibold">Side by side</h2>
      <div class="mt-3 flex flex-wrap items-end gap-3">
        <FormField v-slot="x" label="From"><input :id="x.id" v-model="from" type="date" class="input" /></FormField>
        <FormField v-slot="x" label="Until"><input :id="x.id" v-model="to" type="date" class="input" /></FormField>
        <UCheckbox v-model="all" label="Also what is the same" class="pb-2" />
      </div>
      <p v-if="compared.error.value" role="alert" class="mt-4 text-bad">{{ compared.error.value.message }}</p>
      <p v-else-if="!compared.data.value" class="mt-4 text-quiet">Working it out…</p>
      <p v-else-if="!lines.length" class="mt-4 text-quiet">Every figure is the same for these days.</p>
      <div v-else class="mt-4 overflow-x-auto">
        <table class="w-full min-w-xl"><thead><tr class="border-b border-line text-left text-quiet"><th class="py-2 pr-4 font-medium">Figure</th><th class="py-2 pr-4 text-right font-medium">Real</th><th class="py-2 pr-4 text-right font-medium">Copy</th><th class="py-2 text-right font-medium">Difference</th></tr></thead>
          <tbody class="divide-y divide-line"><tr v-for="l in lines" :key="l.key">
            <th scope="row" class="py-2 pr-4 text-left font-normal" :title="l.about">{{ l.title }}</th><td class="py-2 pr-4 text-right tabular-nums">{{ shown(l, l.real) }}</td><td class="py-2 pr-4 text-right tabular-nums">{{ shown(l, l.copy) }}</td>
            <td class="py-2 text-right tabular-nums" :class="change(l)?.look">{{ change(l)?.text ?? '' }}<span v-if="change(l)?.word" class="sr-only">, {{ change(l)?.word }}</span></td>
          </tr></tbody></table>
      </div>
    </section>
  </template>
  <ModalDialog v-if="making" title="Make a copy" @close="making = false">
    <form class="space-y-4" novalidate @submit.prevent="make">
      <TextField v-model="name" label="Name" :error="form.fields.value.name" />
      <ul class="list-disc space-y-1 pl-5 text-sm text-quiet"><li>Only you can open it.</li><li>It sends no email and contacts nothing outside.</li><li>Wages, payslips, private details of staff, connections and shared links stay behind.</li><li>What you change in it cannot be moved to the real company.</li></ul>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Make the copy</UButton>
    </form>
  </ModalDialog>
  <ModalDialog v-if="removing" title="Remove this copy?" @close="removing = null">
    <p class="text-sm">“{{ removing.name }}” and everything you tried in it are deleted for good. The real company stays as it is.</p>
    <UButton class="mt-4" color="error" :loading="busy" @click="remove">Remove it</UButton>
  </ModalDialog>
</template>
