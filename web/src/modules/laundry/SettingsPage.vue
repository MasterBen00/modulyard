<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, reactive, watch } from 'vue'
import { get, put } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { API, decimal, words, type Settings } from './kit'

const { data, error, refetch } = useQuery({ queryKey: ['laundry-settings'], queryFn: () => get<{ values: Settings; company: string; bookingKey: string | null }>(API + '/settings') })
const form = useForm()
const e = computed(() => form.fields.value)
const v = reactive({ days: [] as number[], closed: '', piecesADay: '', leadDays: '', expressPercent: '', steps: '', bookingOpen: false, reminderDays: '', storageText: '', texts: false })
const days = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday']
watch(data, (loaded) => {
  if (!loaded) return
  const x = loaded.values
  Object.assign(v, { ...x, closed: x.closed.join(', '), steps: x.steps.join('\n'), piecesADay: String(x.piecesADay), leadDays: String(x.leadDays), expressPercent: String(x.expressPercent), reminderDays: String(x.reminderDays), storageText: x.storageText ?? '' })
}, { immediate: true })
async function save() {
  if (!(await form.submit(() => put(API + '/settings', { ...v, closed: words(v.closed), steps: words(v.steps), piecesADay: decimal(v.piecesADay), leadDays: decimal(v.leadDays), expressPercent: decimal(v.expressPercent), reminderDays: decimal(v.reminderDays) })))) return
  await refetch()
  toast('Laundry settings saved')
}
</script>

<template>
  <PageHeader title="Laundry settings" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <form v-else-if="data" class="panel max-w-2xl space-y-4 p-4" novalidate @submit.prevent="save">
    <fieldset class="space-y-2"><legend class="text-sm font-medium">Open days</legend>
      <div class="flex flex-wrap gap-3"><label v-for="(d, i) in days" :key="d" class="flex items-center gap-2 text-sm"><input v-model="v.days" type="checkbox" :value="i + 1"> {{ d }}</label></div>
      <p v-if="e.days" class="text-sm text-bad">{{ e.days }}</p>
    </fieldset>
    <TextField v-model="v.closed" label="Extra days closed" help="Use dates like 2030-01-02, separated by commas." :error="e.closed" />
    <div class="grid gap-3 sm:grid-cols-2">
      <TextField v-model="v.piecesADay" label="Tags per promised day" inputmode="numeric" :error="e.piecesADay" />
      <TextField v-model="v.leadDays" label="Open days to finish" inputmode="numeric" :error="e.leadDays" />
      <TextField v-model="v.expressPercent" label="Express surcharge in percent" inputmode="decimal" :error="e.expressPercent" />
      <TextField v-model="v.reminderDays" label="Days before a collection reminder" inputmode="numeric" :error="e.reminderDays" />
    </div>
    <FormField v-slot="f" label="Piece steps" help="Write one step on each line, in the order you do them." :error="e.steps"><textarea :id="f.id" v-model="v.steps" class="input min-h-32 w-full" :aria-invalid="f.invalid" :aria-describedby="f.describedby" /></FormField>
    <FormField v-slot="f" label="Storage fee text" :error="e.storageText"><textarea :id="f.id" v-model="v.storageText" class="input min-h-20 w-full" :aria-invalid="f.invalid" :aria-describedby="f.describedby" /></FormField>
    <label class="flex items-center gap-2 text-sm"><input v-model="v.texts" type="checkbox"> Text customers when ready and if still here</label>
    <label class="flex items-center gap-2 text-sm"><input v-model="v.bookingOpen" type="checkbox"> Let customers book a collection online</label>
    <a v-if="data.bookingKey" class="link block text-sm" :href="`/laundry-book/${data.company}/${data.bookingKey}`" target="_blank" rel="noreferrer">Open booking page</a>
    <p v-if="form.problem.value && !Object.keys(e).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" :loading="form.busy.value">Save settings</UButton>
  </form>
</template>
