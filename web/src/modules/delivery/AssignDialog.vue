<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { count, useRefresh } from './stops'
import type { Suggestion } from './types'

/** Chooses a driver for some jobs. The suggestion is about the first of them. */
const props = defineProps<{ jobs: { id: string; number: string; recipient: string }[]; date: string; /** The driver has the parcel, so it can only go on by hand. */ out?: boolean }>()
const emit = defineEmits<{ close: []; done: [] }>()
const form = useForm()
const refresh = useRefresh()
const date = ref(props.date)
const driver = ref('')
const handed = ref(false)
const { data, error } = useQuery({ queryKey: computed(() => ['delivery', 'suggest', props.jobs[0]!.id, date.value]), queryFn: () => get<Suggestion[]>(`/api/delivery/jobs/${props.jobs[0]!.id}/drivers?date=${date.value}`), enabled: computed(() => !!date.value) })
async function give() {
  if (!(await form.submit(() => post('/api/delivery/assign', { driver: driver.value || data.value?.[0]?.driver || null, date: date.value || null, jobs: props.jobs.map((j) => j.id), handed: handed.value })))) return
  toast('Given to the driver')
  await refresh()
  emit('done')
  emit('close')
}
</script>

<template>
  <ModalDialog :title="jobs.length === 1 ? `Give ${jobs[0]!.number} to a driver` : `Give ${count(jobs.length, 'job')} to a driver`" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="give">
      <p class="text-sm text-quiet">{{ jobs.slice(0, 4).map((j) => j.recipient).join(', ') }}{{ jobs.length > 4 ? ` and ${jobs.length - 4} more` : '' }}</p>
      <FormField v-slot="x" label="Day" :error="form.fields.value.date"><input :id="x.id" v-model="date" type="date" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <p v-if="error" role="alert" class="text-sm text-bad">{{ error.message }}</p>
      <USkeleton v-else-if="!data" class="h-40 rounded-lg" aria-label="Loading" />
      <p v-else-if="!data.length" class="text-sm">There are no drivers yet. <RouterLink class="link" to="/r/delivery.driver/new">Add a driver</RouterLink></p>
      <fieldset v-else class="space-y-2">
        <legend class="mb-1.5 text-sm font-medium">Driver</legend>
        <label v-for="(s, i) in data" :key="s.driver" class="flex cursor-pointer gap-3 rounded-lg border p-3 text-sm" :class="(driver || data[0]!.driver) === s.driver ? 'border-brand bg-brand/5' : 'border-line hover:bg-raised/60'">
          <input type="radio" name="driver" class="mt-1 accent-(--ui-primary)" :value="s.driver" :checked="(driver || data[0]!.driver) === s.driver" @change="driver = s.driver" />
          <span class="min-w-0"><span class="flex flex-wrap items-center gap-2 font-medium">{{ s.name }}<UBadge v-if="!i && data.length > 1" size="sm" variant="subtle" class="rounded-full">Suggested</UBadge></span><span class="block text-quiet">{{ s.why.join(' · ') }}</span></span>
        </label>
      </fieldset>
      <p v-if="jobs.length > 1 && data?.length" class="text-sm text-quiet">The suggestion looks at {{ jobs[0]!.number }}. The board shows a warning when all of them together are too much.</p>
      <label v-if="out" class="flex items-start gap-2.5 text-sm"><input v-model="handed" type="checkbox" class="mt-0.5" /><span>The parcel is handed over directly to this driver, who has started already</span></label>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <div class="flex flex-wrap gap-2"><UButton type="submit" :loading="form.busy.value" :disabled="!data?.length">Give {{ jobs.length === 1 ? 'it' : 'them' }}{{ date ? ` for ${formatDate(date)}` : '' }}</UButton><UButton color="neutral" variant="outline" @click="emit('close')">Close</UButton></div>
    </form>
  </ModalDialog>
</template>
