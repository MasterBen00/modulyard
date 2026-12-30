<script setup lang="ts">
import { computed, ref } from 'vue'
import { post } from '../../core/api'
import { formatDate } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import TyreLabel from './TyreLabel.vue'
import { DOTS, SEASONS, numberOf, type Named, type TyreSet } from './kit'
import { usePrint } from './print'
import { useSide } from './side'

/** Where this set stands, how deep it is, and putting it on the car. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const path = `/api/garage/tyres/${props.record.id}`
const { data: t, refresh } = useSide<{ set: TyreSet | null; onCar: TyreSet | null; jobs: Named[] }>('garage.tyres', props.record.id, path)
const WHEELS = [['frontLeft', 'Front left'], ['frontRight', 'Front right'], ['rearLeft', 'Rear left'], ['rearRight', 'Rear right']] as const
const depth = computed(() => WHEELS.map(([k, title]) => ({ title, mm: props.record.values[k] as string | null })))
const swapping = ref(false)
const form = useForm()
const v = ref({ place: '', frontLeft: '', frontRight: '', rearLeft: '', rearRight: '', job: '' })
function begin() { v.value = { place: String(props.record.values.place ?? ''), frontLeft: '', frontRight: '', rearLeft: '', rearRight: '', job: t.value?.jobs[0]?.id ?? '' }; swapping.value = true }
async function swap() {
  const x = v.value
  const wheels = Object.fromEntries(WHEELS.map(([k]) => [k, numberOf(x[k])]))
  if (Object.values(wheels).some((n) => Number.isNaN(n))) { form.problem.value = 'Write the depth as a number.'; return }
  if (!(await form.submit(() => post(`${path}/swap`, { ...wheels, place: x.place.trim() || null, job: x.job || null })))) return
  swapping.value = false
  toast('Written down')
  await refresh()
}
const { printing, print } = usePrint<boolean>()
const inviting = ref(false)
const invite = async () => { inviting.value = false; await attempt(async () => { const { asked, without } = await post<{ asked: number; without: number }>('/api/garage/tyres/invite', { season: props.record.values.season }); toast(`${asked} owners got a mail${without ? `, ${without} have no mail address` : ''}`) }) }
</script>

<template>
  <section class="panel space-y-3 p-4 text-sm" aria-label="This set"><h2 class="font-semibold">{{ SEASONS[String(record.values.season)] }} tyres</h2><p>{{ record.values.state === 'STORED' ? `They are here${record.values.place ? `, place ${record.values.place}` : ''}${record.values.storedOn ? `, since ${formatDate(record.values.storedOn as string)}` : ''}.` : record.values.state === 'ON_CAR' ? 'They are on the car.' : 'They are gone.' }}</p>
    <dl class="grid grid-cols-2 gap-2"><div v-for="d in depth" :key="d.title" class="rounded-md border border-line p-2"><dt class="text-quiet">{{ d.title }}</dt><dd class="tabular-nums">{{ d.mm ? `${Number(d.mm)} mm` : 'not measured' }}</dd></div></dl>
    <p v-if="t?.set?.least" class="flex items-center gap-2"><span class="size-3 rounded-full" :class="DOTS[t.set.colour ?? 'NONE']" aria-hidden="true" />{{ t.set.colour === 'RED' ? 'Too worn to drive with' : t.set.colour === 'AMBER' ? 'New ones are needed soon' : 'Good for the next season' }}</p>
    <div class="flex flex-wrap gap-2"><UButton v-if="record.values.state === 'STORED' && can('garage.floor.work')" size="sm" @click="begin">Put them on the car</UButton><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-printer" @click="print(true)">Labels</UButton><UButton v-if="record.values.state === 'STORED' && record.values.season !== 'ALL' && can('garage.desk.work')" size="sm" color="neutral" variant="ghost" @click="inviting = true">Invite all for {{ SEASONS[String(record.values.season)]?.toLowerCase() }} tyres</UButton></div>
    <ModalDialog v-if="swapping" title="Change the tyres" @close="swapping = false"><form class="space-y-4 text-sm" novalidate @submit.prevent="swap"><template v-if="t?.onCar"><p>{{ SEASONS[t.onCar.season] }} tyres{{ t.onCar.brand ? ` ${t.onCar.brand}` : '' }} come off the car and stay here. How deep are they, in mm?</p><div class="grid grid-cols-2 gap-3"><TextField v-for="[k, title] in WHEELS" :key="k" v-model="v[k]" :label="title" inputmode="decimal" :error="form.fields.value[k]" /></div><TextField v-model="v.place" label="Where they stand" maxlength="60" :error="form.fields.value.place" /></template><p v-else>We know of no other set on this car, so nothing goes on the shelf. When there is one, add it first as "On the car".</p>
      <FormField v-if="t?.jobs.length" v-slot="x" label="Put storing on the bill of"><select :id="x.id" v-model="v.job" class="input"><option value="">No bill</option><option v-for="j in t.jobs" :key="j.id" :value="j.id">{{ j.name }}</option></select></FormField><p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">Done</UButton></div></form></ModalDialog>
    <ModalDialog v-if="inviting" title="Invite everybody?" @close="inviting = false"><div class="space-y-4 text-sm"><p>Every owner whose {{ SEASONS[String(record.values.season)]?.toLowerCase() }} tyres are here gets a mail with the way to book a time. Nobody gets it twice in three months.</p><div class="flex justify-end"><UButton @click="invite">Send the mails</UButton></div></div></ModalDialog>
    <TyreLabel v-if="printing" :record="record" /></section>
</template>
