<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatNumber } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import FileButton from '../../core/ui/FileButton.vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

interface Pack { code: string; name: string; publisher: string; country: string | null; version: number; reviewedBy: string | null; reviewedOn: string | null; about: string | null }
interface Shown extends Omit<Pack, 'version'> { rules: number; here: number | null; since: string | null; offered: Pack | null }
interface Look { pack: Pack; here: number | null; steps: { key: string; name: string; detail: string | null; reference: string | null; state: 'NEW' | 'CHANGED' | 'SAME' | 'GONE'; duties: number }[] }
const client = useQueryClient()
const count = (n: number, one: string, more = `${one}s`) => `${formatNumber(n)} ${n === 1 ? one : more}`
const { data, error } = useQuery({ queryKey: ['risk-packs'], queryFn: () => get<Shown[]>('/api/risk/packs') })
const reading = useForm()
const form = useForm()
const look = ref<Look | null>(null)
const person = ref<string | null>(null)
const personName = ref('')
const duties = ref(true)
const open = (pack: unknown) => reading.submit(async () => { form.problem.value = ''; look.value = await post<Look>('/api/risk/packs/look', pack) })
async function choose(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  if (!file) return
  const text = await file.text()
  input.value = ''
  let pack: unknown
  try { pack = JSON.parse(text) } catch { reading.problem.value = 'This file cannot be read. Choose the .json file of a set.'; return }
  await open(pack)
}
const states = { NEW: 'New', CHANGED: 'Changed', SAME: 'As before', GONE: 'Not in it any more' }
const hasDuties = computed(() => look.value?.steps.some((s) => s.duties && s.state !== 'GONE'))
async function install() {
  let said = ''
  const ok = await form.submit(async () => {
    const d = await post<{ added: number; changed: number; gone: number; duties: number }>('/api/risk/packs/install', { pack: look.value!.pack, assigneeId: person.value, duties: duties.value })
    said = `${count(d.added, 'requirement')} added${d.changed ? `, ${d.changed} changed` : ''}${d.gone ? `, ${d.gone} not in the set any more` : ''}${d.duties ? `, with ${count(d.duties, 'duty', 'duties')}` : ''}`
  })
  if (!ok) return
  look.value = null
  toast(said)
  await client.invalidateQueries({ queryKey: ['risk-packs'] })
}
const reviewed = (p: Pick<Pack, 'reviewedBy' | 'reviewedOn'>) => (p.reviewedBy ? `Checked by ${p.reviewedBy}${p.reviewedOn ? ` on ${formatDate(p.reviewedOn)}` : ''}, says the publisher` : 'Not checked by an expert')

const making = ref(false)
const make = ref({ name: '', publisher: '', country: '', version: '1', reviewedBy: '', reviewedOn: '', about: '' })
const makeForm = useForm()
async function download() {
  const m = make.value
  const ok = await makeForm.submit(async () => {
    const pack = await post<Pack>('/api/risk/packs/make', { ...m, version: Number(m.version) || 1, reviewedBy: m.reviewedBy || null, reviewedOn: m.reviewedOn || null, country: m.country || null, about: m.about || null })
    const link = document.createElement('a')
    link.href = URL.createObjectURL(new Blob([JSON.stringify(pack, null, 2)], { type: 'application/json' }))
    link.download = `${pack.code}-${pack.version}.json`
    link.click()
    setTimeout(() => URL.revokeObjectURL(link.href), 10_000)
  })
  if (ok) making.value = false
}
</script>

<template>
  <PageHeader title="Sets of requirements" note="Written once by people who know the rules, and used by many companies.">
    <UButton color="neutral" variant="outline" icon="i-lucide-file-down" @click="making = true">Make a set</UButton>
    <FileButton label="Choose a file" accept=".json,application/json" :busy="reading.busy.value" @change="choose" />
  </PageHeader>
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <p v-if="reading.problem.value" role="alert" class="mb-4 text-sm text-bad">{{ reading.fields.value.pack ?? reading.problem.value }}</p>
  <USkeleton v-if="!data && !error" class="h-40 w-full rounded-xl" />
  <ul v-else-if="data" class="grid gap-4 lg:grid-cols-2" aria-label="Sets">
    <li v-for="p in data" :key="p.code" class="panel flex flex-col gap-3 p-5">
      <div><h2 class="font-semibold break-words">{{ p.name }}</h2><p class="text-sm text-quiet">{{ p.publisher }}<template v-if="p.country">, {{ p.country }}</template>. {{ count(p.rules, 'requirement') }}.</p></div>
      <p v-if="p.about" class="text-sm">{{ p.about }}</p>
      <p class="text-sm" :class="!p.reviewedBy && 'text-warning'">{{ reviewed(p) }}.</p>
      <div class="mt-auto flex flex-wrap items-center gap-3"><UButton v-if="p.offered" :variant="p.here ? 'solid' : 'outline'" :color="p.here ? 'primary' : 'neutral'" @click="open(p.offered)">{{ p.here ? `See version ${p.offered.version}` : 'Look inside' }}</UButton><p v-if="p.here" class="text-sm text-quiet">You use version {{ p.here }}<template v-if="p.since"> since {{ formatDate(p.since) }}</template>.</p></div>
    </li>
  </ul>
  <p class="mt-6 max-w-2xl text-sm text-quiet">A set helps you not to forget something. It is no legal advice, and no set is complete: ask somebody who knows the rules of your country and your trade.</p>

  <ModalDialog v-if="look" :title="look.pack.name" wide @close="look = null">
    <form class="space-y-4 text-sm" novalidate @submit.prevent="install">
      <p>Version {{ look.pack.version }} from {{ look.pack.publisher }}<template v-if="look.here">. You use version {{ look.here }}</template>. {{ reviewed(look.pack) }}.</p>
      <ul class="max-h-80 divide-y divide-line overflow-y-auto rounded-lg border border-line" aria-label="What is in it">
        <li v-for="s in look.steps" :key="s.key" class="p-3"><p class="flex items-start justify-between gap-3"><span class="font-medium break-words">{{ s.name }}</span><span v-if="look.here" class="shrink-0 text-xs" :class="s.state === 'SAME' ? 'text-quiet' : 'font-medium text-brand'">{{ states[s.state] }}</span></p><p v-if="s.detail" class="mt-1">{{ s.detail }}</p><p v-if="s.reference || s.duties" class="mt-1 text-xs text-quiet">{{ [s.reference, s.duties ? count(s.duties, 'duty', 'duties') : ''].filter(Boolean).join('. ') }}</p></li>
      </ul>
      <FormField v-slot="x" label="Who looks after the new ones" :error="form.fields.value.assigneeId" help="Empty: nobody yet. The duties are then yours."><LinkInput :id="x.id" v-model="person" link-to="platform.member" :label="personName" :invalid="x.invalid" :describedby="x.describedby" @picked="personName = $event?.label ?? ''" /></FormField>
      <label v-if="hasDuties" class="flex cursor-pointer items-center gap-3"><input v-model="duties" type="checkbox" />Also add the duties that come back, first due in a month</label>
      <p v-if="look.here" class="text-quiet">What you changed yourself stays. Everything that is new in the set goes back to “Not checked yet”.</p>
      <p v-if="form.problem.value && !form.fields.value.assigneeId" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">{{ look.here ? 'Use this version' : 'Add to our requirements' }}</UButton>
    </form>
  </ModalDialog>
  <ModalDialog v-if="making" title="Make a set" @close="making = false">
    <form class="space-y-4 text-sm" novalidate @submit.prevent="download">
      <p>All your requirements and their duties go into one file that other companies can use. Nothing about whether you meet them is in it.</p>
      <TextField v-model="make.name" label="Name" required maxlength="200" :error="makeForm.fields.value.name" /><TextField v-model="make.publisher" label="Who writes it" required maxlength="200" :error="makeForm.fields.value.publisher" />
      <div class="grid gap-4 sm:grid-cols-2"><TextField v-model="make.country" label="Country" maxlength="100" /><TextField v-model="make.version" label="Version" inputmode="numeric" /><TextField v-model="make.reviewedBy" label="Expert who checked it" maxlength="200" /><TextField v-model="make.reviewedOn" label="Checked on" type="date" /></div>
      <TextField v-model="make.about" label="What it is about" maxlength="1000" />
      <p v-if="makeForm.problem.value && !Object.keys(makeForm.fields.value).length" role="alert" class="text-bad">{{ makeForm.problem.value }}</p>
      <UButton type="submit" icon="i-lucide-file-down" :loading="makeForm.busy.value">Download the file</UButton>
    </form>
  </ModalDialog>
</template>
