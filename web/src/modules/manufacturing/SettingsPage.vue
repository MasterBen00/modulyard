<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, put } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

interface Settings { overhead: string; plannedTime: boolean; changesNeeded: boolean; daysOff: number[] }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['production-settings'], queryFn: () => get<Settings>('/api/manufacturing/settings') })
const form = useForm()
const overhead = ref('0')
const changes = ref(false)
const planned = ref(true)
const off = ref<number[]>([])
const week = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday']
watch(data, (s) => { if (s) [overhead.value, planned.value, changes.value, off.value] = [String(Number(s.overhead)), s.plannedTime, s.changesNeeded, [...s.daysOff]] }, { immediate: true })
async function save() {
  if (await form.submit(() => put('/api/manufacturing/settings', { overhead: overhead.value || 0, plannedTime: planned.value, changesNeeded: changes.value, daysOff: off.value }))) toast('Saved')
  await client.invalidateQueries({ queryKey: ['production-settings'] })
}
</script>

<template>
  <PageHeader title="Production settings" />
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <form v-else-if="data" class="panel max-w-2xl space-y-5 p-5 sm:p-6" novalidate @submit.prevent="save">
    <FormField v-slot="x" label="Overhead, % of labour and machine cost" :error="form.fields.value.overhead" help="A share of rent, power and the like. It is added to the cost of every product from now on."><input :id="x.id" v-model="overhead" class="input max-w-32 text-right tabular-nums" inputmode="decimal" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
    <label class="flex cursor-pointer items-start gap-3 text-sm"><input v-model="planned" type="checkbox" class="mt-0.5" /><span><span class="font-medium">Count the planned minutes when nobody recorded time</span><span class="block text-quiet">For steps that were reported without pressing Start. Without this they cost nothing.</span></span></label>
    <label class="flex cursor-pointer items-start gap-3 text-sm"><input v-model="changes" type="checkbox" class="mt-0.5" /><span><span class="font-medium">A new version of a material list needs an engineering change</span><span class="block text-quiet">Who approves it is set under <RouterLink class="link" to="/r/organisation.approval_rule">Approval rules</RouterLink>.</span></span></label>
    <fieldset class="text-sm"><legend class="font-medium">Free days</legend><p class="text-quiet">The schedule plans no work on them.</p><div class="mt-2 flex flex-wrap gap-x-5 gap-y-2"><label v-for="(d, i) in week" :key="d" class="flex items-center gap-2"><input v-model="off" type="checkbox" :value="i + 1" />{{ d }}</label></div><p v-if="form.fields.value.daysOff" class="mt-1 text-bad">{{ form.fields.value.daysOff }}</p></fieldset>
    <p class="text-sm text-quiet">What an hour costs is set for each <RouterLink to="/r/manufacturing.work_centre" class="link">work centre</RouterLink>.</p>
    <p v-if="form.problem.value && !form.fields.value.overhead" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" :loading="form.busy.value">Save</UButton>
  </form>
</template>
