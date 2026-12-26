<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, put } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

type Texts = 'depotName' | 'depotAddress' | 'depotLat' | 'depotLng' | 'startTime' | 'proof' | 'note'
type Numbers = 'speed' | 'stopMinutes' | 'mostTries' | 'locationDays' | 'trackDays'
type Switches = 'tellPlanned' | 'tellOnWay' | 'tellResult' | 'sms' | 'autoJobs' | 'pickDay'
interface Slow { from: string; to: string; percent: number | string }
type Values = Record<Texts, string | null> & Record<Numbers, number> & Record<Switches, boolean> & { checkPoints: string[]; slowTimes: Slow[] }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['delivery', 'settings'], queryFn: () => get<{ values: Values; smsReady: boolean }>('/api/delivery/settings'), refetchOnWindowFocus: false })
const form = useForm()
const texts = ref({} as Record<Texts, string>)
const numbers = ref({} as Record<Numbers, string>)
const points = ref('')
const slow = ref<Slow[]>([])
const on = ref({} as Record<Switches, boolean>)
const wholes: { key: Numbers; title: string; about: string; part: 'times' | 'keep' }[] = [
  { key: 'speed', title: 'Usual speed, km an hour', about: 'Used for arrival times. Distances are straight lines, so take a lower number than on the road.', part: 'times' },
  { key: 'stopMinutes', title: 'Minutes for one stop', about: 'Parking, walking, signing.', part: 'times' },
  { key: 'mostTries', title: 'Tries before it goes back', about: 'After this many tries the board suggests giving it back to the sender.', part: 'times' },
  { key: 'trackDays', title: 'Days a tracking link works after the end', about: '', part: 'keep' },
  { key: 'locationDays', title: 'Days to keep where drivers were', about: 'Then the places are deleted. The distance of the route stays.', part: 'keep' },
]
const switches: { key: Switches; title: string; about: string }[] = [
  { key: 'tellPlanned', title: 'When it is planned', about: 'With the day, the time and the cash to have ready.' }, { key: 'tellOnWay', title: 'When the driver leaves', about: 'With the expected time, and the code for the door when you use codes.' }, { key: 'tellResult', title: 'When it is delivered, or did not work', about: '' },
]
const proofs = { ANY: 'A photo, signature, code or scan', PHOTO: 'Photo', SIGNATURE: 'Signature', CODE: 'Code the customer got', BARCODE: 'Scan of every parcel', NONE: 'Nothing' }
watch(data, (d) => {
  if (!d) return
  const v = d.values
  texts.value = { depotName: v.depotName ?? '', depotAddress: v.depotAddress ?? '', depotLat: v.depotLat ?? '', depotLng: v.depotLng ?? '', startTime: v.startTime ?? '', proof: v.proof ?? 'ANY', note: v.note ?? '' }
  numbers.value = Object.fromEntries(wholes.map((w) => [w.key, String(v[w.key])])) as Record<Numbers, string>
  on.value = { tellPlanned: v.tellPlanned, tellOnWay: v.tellOnWay, tellResult: v.tellResult, sms: v.sms, autoJobs: v.autoJobs, pickDay: v.pickDay }
  points.value = v.checkPoints.join('\n')
  slow.value = v.slowTimes.map((s) => ({ ...s }))
}, { immediate: true })
async function save() {
  const t = texts.value
  const place = (text: string) => (/^-?\d{1,3}(\.\d+)?$/.test(text.trim()) ? text.trim() : text.trim() ? '999' : null)
  const whole = Object.fromEntries(Object.entries(numbers.value).map(([k, n]) => [k, /^\d{1,6}$/.test(n.trim()) ? Number(n) : -1]))
  if (!(await form.submit(() => put('/api/delivery/settings', { ...on.value, ...whole, ...t, checkPoints: points.value.split('\n'), slowTimes: slow.value.map((s) => ({ ...s, percent: Math.round(Number(s.percent)) || 0 })), depotAddress: t.depotAddress || null, note: t.note || null, depotLat: place(t.depotLat), depotLng: place(t.depotLng) })))) return
  toast('Saved')
  await client.invalidateQueries({ queryKey: ['delivery'] })
}
const finding = ref(false)
function useHere() {
  finding.value = true
  navigator.geolocation.getCurrentPosition(({ coords }) => { texts.value.depotLat = coords.latitude.toFixed(6); texts.value.depotLng = coords.longitude.toFixed(6); finding.value = false }, () => { toast('Your browser did not say where you are.', true); finding.value = false }, { enableHighAccuracy: true, timeout: 20_000 })
}
</script>

<template>
  <PageHeader title="Delivery settings" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <form v-else-if="data" class="max-w-2xl space-y-6" novalidate @submit.prevent="save">
    <section class="panel space-y-5 p-5 sm:p-6" aria-label="Depot">
      <div><h2 class="font-semibold">Depot</h2><p class="mt-1 text-sm text-quiet">Where every route starts and ends.</p></div>
      <TextField v-model="texts.depotName" label="Name" required maxlength="200" :error="form.fields.value.depotName" />
      <FormField v-slot="x" label="Address" :error="form.fields.value.depotAddress"><textarea :id="x.id" v-model="texts.depotAddress" class="input min-h-16" maxlength="1000" /></FormField>
      <div class="grid gap-4 sm:grid-cols-2"><TextField v-model="texts.depotLat" label="Latitude" placeholder="23.8103" inputmode="text" :error="form.fields.value.depotLat" /><TextField v-model="texts.depotLng" label="Longitude" placeholder="90.4125" inputmode="text" :error="form.fields.value.depotLng" /></div>
      <div class="flex flex-wrap items-center gap-3"><UButton color="neutral" variant="outline" icon="i-lucide-locate" :loading="finding" @click="useHere">I am at the depot now</UButton><p class="text-sm text-quiet">Or copy both numbers from a map app.</p></div>
    </section>
    <section class="panel space-y-5 p-5 sm:p-6" aria-label="Routes">
      <h2 class="font-semibold">Routes</h2>
      <TextField v-model="texts.startTime" label="Routes leave at" class="max-w-28" placeholder="09:00" :error="form.fields.value.startTime" />
      <FormField v-for="w in wholes.filter((w) => w.part === 'times')" :key="w.key" v-slot="x" :label="w.title" :help="w.about" :error="form.fields.value[w.key]"><input :id="x.id" v-model="numbers[w.key]" class="input max-w-28 text-right tabular-nums" inputmode="numeric" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <fieldset class="space-y-2 text-sm">
        <legend class="font-medium">Slow hours in the traffic</legend>
        <div v-for="(w, i) in slow" :key="i" class="flex flex-wrap items-center gap-2"><input v-model="w.from" class="input w-20" placeholder="07:30" :aria-label="`From, line ${i + 1}`" />to<input v-model="w.to" class="input w-20" placeholder="10:00" :aria-label="`To, line ${i + 1}`" />at<input v-model="w.percent" class="input w-16 text-right" inputmode="numeric" :aria-label="`Percent of the usual speed, line ${i + 1}`" /><span>% of the usual speed</span><UButton color="neutral" variant="ghost" size="sm" icon="i-lucide-x" :aria-label="`Remove line ${i + 1}`" @click="slow.splice(i, 1)" /></div>
        <p v-if="form.fields.value.slowTimes" role="alert" class="text-bad">{{ form.fields.value.slowTimes }}</p>
        <UButton v-if="slow.length < 10" color="neutral" variant="outline" size="sm" icon="i-lucide-plus" @click="slow.push({ from: '', to: '', percent: 60 })">Add slow hours</UButton>
      </fieldset>
      <FormField v-slot="x" label="Proof at the door" help="For new jobs. You can choose something else on each job." :error="form.fields.value.proof"><select :id="x.id" v-model="texts.proof" class="input max-w-80"><option v-for="(title, key) in proofs" :key="key" :value="key">{{ title }}</option></select></FormField>
      <FormField v-slot="x" label="Vehicle check before leaving" help="One point on each line, such as Tyres. The driver cannot start before every point has an answer. Leave it empty for no check." :error="form.fields.value.checkPoints"><textarea :id="x.id" v-model="points" class="input min-h-24" :aria-describedby="x.describedby" /></FormField>
      <label class="flex items-start gap-2.5 text-sm"><input v-model="on.autoJobs" type="checkbox" class="mt-0.5" /><span><span class="font-medium">Make jobs by themselves</span><span class="block text-quiet">When goods for a customer leave the stock. Without the stock module, when an order is confirmed. It needs an address.</span></span></label>
    </section>
    <section class="panel space-y-5 p-5 sm:p-6" aria-label="Messages to customers">
      <div><h2 class="font-semibold">Messages to customers</h2><p class="mt-1 text-sm text-quiet">By email, with a link to follow the parcel. A job without an email address sends none.</p></div>
      <label v-for="s in switches" :key="s.key" class="flex items-start gap-2.5 text-sm"><input v-model="on[s.key]" type="checkbox" class="mt-0.5" /><span><span class="font-medium">{{ s.title }}</span><span v-if="s.about" class="block text-quiet">{{ s.about }}</span></span></label>
      <label class="flex items-start gap-2.5 text-sm"><input v-model="on.pickDay" type="checkbox" class="mt-0.5" /><span><span class="font-medium">Customers may choose another day</span><span class="block text-quiet">Behind their link, up to 3 times and only while no driver is on the way. They see the days and times with room in their area. They can also say where to leave the parcel.</span></span></label>
      <label class="flex items-start gap-2.5 text-sm"><input v-model="on.sms" type="checkbox" class="mt-0.5" /><span><span class="font-medium">Also a text message when the driver leaves</span><span class="block text-quiet">{{ data.smsReady ? 'Your SMS service is connected.' : 'This works once an SMS service is connected under Connections.' }}</span></span></label>
      <FormField v-slot="x" label="Text in every email" help="Such as how to reach you." :error="form.fields.value.note"><textarea :id="x.id" v-model="texts.note" class="input min-h-20" maxlength="2000" :aria-describedby="x.describedby" /></FormField>
    </section>
    <section class="panel space-y-5 p-5 sm:p-6" aria-label="Privacy">
      <h2 class="font-semibold">Privacy</h2>
      <FormField v-for="w in wholes.filter((w) => w.part === 'keep')" :key="w.key" v-slot="x" :label="w.title" :help="w.about || undefined" :error="form.fields.value[w.key]"><input :id="x.id" v-model="numbers[w.key]" class="input max-w-28 text-right tabular-nums" inputmode="numeric" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
    </section>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" :loading="form.busy.value">Save</UButton>
  </form>
  <USkeleton v-else class="h-96 max-w-2xl rounded-xl" aria-label="Loading" />
</template>
