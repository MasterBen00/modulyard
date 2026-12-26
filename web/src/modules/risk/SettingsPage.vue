<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, put } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

interface Settings { mediumFrom: number; highFrom: number; extremeFrom: number; alertUserId: string | null; alertUser: string | null }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['risk-settings'], queryFn: () => get<Settings>('/api/risk/settings') })
const form = useForm()
const medium = ref(''), high = ref(''), extreme = ref('')
const person = ref<string | null>(null)
const personName = ref('')
watch(data, (s) => {
  if (!s) return
  medium.value = String(s.mediumFrom)
  high.value = String(s.highFrom)
  extreme.value = String(s.extremeFrom)
  person.value = s.alertUserId
  personName.value = s.alertUser ?? ''
}, { immediate: true })
async function save() {
  if (await form.submit(() => put('/api/risk/settings', { mediumFrom: Number(medium.value), highFrom: Number(high.value), extremeFrom: Number(extreme.value), alertUserId: person.value }))) toast('Saved')
  await client.invalidateQueries({ queryKey: ['risk-settings'] })
}

const page = useQuery({ queryKey: ['risk-concern-page'], queryFn: () => get<{ active: boolean; intro: string | null; address: string }>('/api/risk/concerns/page') })
const pageForm = useForm()
const on = ref(false)
const intro = ref('')
const origin = window.location.origin
watch(page.data, (p) => { if (p) { on.value = p.active; intro.value = p.intro ?? '' } }, { immediate: true })
async function savePage() {
  if (await pageForm.submit(() => put('/api/risk/concerns/page', { active: on.value, intro: intro.value || null }))) toast('Saved')
  await client.invalidateQueries({ queryKey: ['risk-concern-page'] })
}
</script>

<template>
  <PageHeader title="Risk settings" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <form v-else-if="data" class="panel max-w-2xl space-y-5 p-5 sm:p-6" novalidate @submit.prevent="save">
    <h2 class="font-semibold">Scores</h2>
    <p class="text-sm text-quiet">A score is chance times effect, from 1 to 25. Earlier scores keep the level they had.</p>
    <div class="grid grid-cols-1 gap-4 sm:grid-cols-3"><TextField v-model="medium" label="Medium from" inputmode="numeric" :error="form.fields.value.mediumFrom" /><TextField v-model="high" label="High from" inputmode="numeric" :error="form.fields.value.highFrom" /><TextField v-model="extreme" label="Extreme from" inputmode="numeric" :error="form.fields.value.extremeFrom" /></div>
    <h2 class="border-t border-line pt-5 font-semibold">Messages</h2>
    <FormField v-slot="x" label="Who hears about new incidents" :error="form.fields.value.alertUserId" help="Empty: everyone who may investigate incidents."><LinkInput :id="x.id" v-model="person" link-to="platform.member" :label="personName" :invalid="x.invalid" :describedby="x.describedby" /></FormField>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" :loading="form.busy.value">Save</UButton>
  </form>
  <form v-if="page.data.value" class="panel mt-6 max-w-2xl space-y-5 p-5 sm:p-6" novalidate @submit.prevent="savePage">
    <h2 class="font-semibold">Private reports</h2>
    <p class="text-sm text-quiet">A page where anybody can report something that is wrong, with or without a name.</p>
    <label class="flex min-h-9 items-center gap-2"><input v-model="on" type="checkbox" />The page is on</label>
    <p v-if="page.data.value.active" class="text-sm break-all"><a :href="page.data.value.address" target="_blank" rel="noopener" class="link">{{ origin }}{{ page.data.value.address }}</a></p>
    <FormField v-slot="x" label="Words above the form" :error="pageForm.fields.value.intro"><textarea :id="x.id" v-model="intro" class="input min-h-24" rows="4" maxlength="2000" :aria-describedby="x.describedby" /></FormField>
    <p v-if="pageForm.problem.value && !pageForm.fields.value.intro" role="alert" class="text-sm text-bad">{{ pageForm.problem.value }}</p>
    <UButton type="submit" :loading="pageForm.busy.value">Save page</UButton>
  </form>
</template>
