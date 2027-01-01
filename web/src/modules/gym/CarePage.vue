<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate } from '../../core/format'
import { can } from '../../core/session'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { many } from './kit'

/** Members who may leave, with a place to write down what they said. */
interface Risk { member: string; name: string; phone: string | null; email: string | null; why: string; last: string | null; days: number | null; lately: number; earlier: number; trainer: string | null; talkedOn: string | null; talked: string | null; nextOn: string | null }
const RESULTS: Record<string, string> = { COMING: 'Comes again', LATER: 'Comes later', SILENT: 'No answer', UNHAPPY: 'Not happy', LEAVES: 'Wants to leave' }
const HOW: Record<string, string> = { CALL: 'Call', MAIL: 'Email', MESSAGE: 'Message', TALK: 'In the gym' }
const client = useQueryClient()
const mine = ref(false)
const { data, error } = useQuery({ queryKey: computed(() => ['gym', 'care', mine.value]), queryFn: () => get<Risk[]>(`/api/gym/care?mine=${mine.value}`), placeholderData: (x) => x })
const reason = (r: Risk) => (r.why === 'NEVER' ? 'Never came' : r.why === 'AWAY' ? `Not here for ${many(r.days ?? 0, 'day')}` : `${many(r.lately, 'visit')} in four weeks, ${r.earlier} in the four weeks before`)
const talk = ref<Risk | null>(null)
const f = reactive({ how: 'CALL', result: 'COMING', text: '', nextOn: '' })
const form = useForm()
function open(r: Risk) { Object.assign(f, { how: r.phone ? 'CALL' : 'MAIL', result: 'COMING', text: '', nextOn: '' }); talk.value = r }
async function save() {
  if (!(await form.submit(() => post('/api/records/gym.care', { memberId: talk.value!.member, how: f.how, result: f.result, text: f.text.trim() || null, nextOn: f.nextOn || null })))) return
  talk.value = null
  toast('Saved')
  await Promise.all(['gym', 'list', 'side'].map((k) => client.invalidateQueries({ queryKey: [k] })))
}
</script>

<template>
  <PageHeader title="Who may leave" note="They never came, stay away, or come half as often as before. Agree on a day to talk again, and they are off the list until then."><label class="flex items-center gap-2 text-sm"><input v-model="mine" type="checkbox">Only my members</label></PageHeader>
  <p v-if="error && !data" role="alert" class="text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-96 w-full rounded-xl" aria-label="Loading" />
  <p v-else-if="!data.length" class="panel p-6 text-sm">Nobody stays away. Well done.</p>
  <ul v-else class="grid grid-cols-1 gap-4 text-sm md:grid-cols-2 xl:grid-cols-3">
    <li v-for="r in data" :key="r.member" class="panel flex flex-col p-4"><div class="flex items-start justify-between gap-2"><RouterLink :to="`/r/gym.member/${r.member}`" class="link text-base font-semibold">{{ r.name }}</RouterLink><span v-if="r.last" class="text-xs text-quiet">{{ formatDate(r.last) }}</span></div>
      <p class="mt-1" :class="r.why === 'LESS' ? 'text-warning' : 'text-bad'">{{ reason(r) }}</p><p v-if="r.trainer" class="text-xs text-quiet">Trainer: {{ r.trainer }}</p><p v-if="r.talkedOn" class="mt-1 text-xs">Last talk {{ formatDate(r.talkedOn) }}: {{ RESULTS[r.talked ?? ''] }}</p>
      <div class="mt-auto flex flex-wrap items-center gap-2 pt-3"><UButton v-if="can('gym.care.create')" size="sm" :aria-label="`Write down a talk with ${r.name}`" @click="open(r)">Write down a talk</UButton><UButton v-if="r.phone" size="sm" color="neutral" variant="outline" icon="i-lucide-phone" :href="`tel:${r.phone}`" :aria-label="`Call ${r.name}`" /><UButton v-if="r.email" size="sm" color="neutral" variant="outline" icon="i-lucide-mail" :href="`mailto:${r.email}`" :aria-label="`Write to ${r.name}`" /></div></li>
  </ul>
  <ModalDialog v-if="talk" :title="`Talk with ${talk.name}`" @close="talk = null"><form class="space-y-4 text-sm" novalidate @submit.prevent="save"><div class="grid grid-cols-2 gap-4"><FormField v-slot="x" label="How"><select :id="x.id" v-model="f.how" class="input"><option v-for="(t, k) in HOW" :key="k" :value="k">{{ t }}</option></select></FormField><FormField v-slot="x" label="What came of it"><select :id="x.id" v-model="f.result" class="input"><option v-for="(t, k) in RESULTS" :key="k" :value="k">{{ t }}</option></select></FormField></div>
    <FormField v-slot="x" label="What they said"><textarea :id="x.id" v-model="f.text" class="input min-h-24" /></FormField><TextField v-model="f.nextOn" label="Ask again on" type="date" help="Until then they are not on this list." :error="form.fields.value.nextOn" /><p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end gap-2"><UButton type="button" color="neutral" variant="outline" @click="talk = null">Cancel</UButton><UButton type="submit" :loading="form.busy.value">Save</UButton></div></form></ModalDialog>
</template>
