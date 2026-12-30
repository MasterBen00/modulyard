<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { API, decimal, tagLink } from './kit'

const props = defineProps<{ record: Rec; type: RecordType }>()
const client = useQueryClient()
const path = computed(() => API + '/loads/' + props.record.id)
const { data, error } = useQuery({ queryKey: computed(() => ['side', 'laundry-load', props.record.id]), queryFn: () => get<{ load: Rec; tags: string[] }>(path.value), enabled: () => can('laundry.floor.work') })
const actual = ref('')
const alerts = ref<string[]>([])
const form = useForm()
async function finish() {
  if (!(await form.submit(async () => { alerts.value = (await post<{ alerts: string[] }>(path.value + '/finish', { checkedHeat: decimal(actual.value) })).alerts }))) return
  await Promise.all(['record', 'side', 'list'].map((key) => client.invalidateQueries({ queryKey: [key] })))
}
</script>

<template>
  <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
  <section v-if="data" class="panel space-y-3 p-4 text-sm" aria-label="Machine load">
    <h2 class="font-semibold">Pieces in this load</h2>
    <ul class="flex flex-wrap gap-2"><li v-for="tag in data.tags" :key="tag"><RouterLink class="link" :to="tagLink(tag)">{{ tag }}</RouterLink></li></ul>
    <form v-if="!data.load.values.finishedAt" class="space-y-3" novalidate @submit.prevent="finish">
      <TextField v-model="actual" label="Checked temperature in °C" inputmode="numeric" required :error="form.fields.value.checkedHeat" />
      <p v-if="form.problem.value && !form.fields.value.checkedHeat" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Finish load</UButton>
    </form>
    <p v-if="alerts.length" role="status" class="break-words text-warning">Check these pieces. The load was too hot for {{ alerts.join(', ') }}.</p>
  </section>
</template>
