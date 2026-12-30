<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, today } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import TextField from '../../core/ui/TextField.vue'
import { can } from '../../core/session'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

/** Somebody is away: others take over their bookings. */
interface Job { type: 'booking' | 'session'; id: string; version: number; title: string; about: string; date: string; time: string; minutes: number; branch: string | null; options: { id: string; name: string }[]; suggested: string | null }
const client = useQueryClient()
const who = ref<string | null>(null)
const from = ref(today())
const to = ref(today())
const ready = computed(() => !!who.value && !!from.value && !!to.value)
const { data, error, isFetching } = useQuery({
  queryKey: computed(() => ['bookings', 'stand-ins', who.value, from.value, to.value]), enabled: ready, staleTime: 0, retry: false,
  queryFn: () => get<{ name: string; jobs: Job[] }>(`/api/bookings/stand-ins?resource=${who.value}&from=${from.value}&to=${to.value}`),
})
const chosen = ref<Record<string, string>>({})
watch(data, (d) => { chosen.value = Object.fromEntries((d?.jobs ?? []).map((j) => [j.id, j.suggested ?? ''])) }, { immediate: true })
const block = ref(false)
const reason = ref('')
const count = computed(() => Object.values(chosen.value).filter(Boolean).length)
const open = computed(() => (data.value?.jobs.length ?? 0) - count.value)
const form = useForm()
async function save() {
  const changes = data.value!.jobs.filter((j) => chosen.value[j.id]).map((j) => ({ type: j.type, id: j.id, version: j.version, to: chosen.value[j.id] }))
  if (block.value && !reason.value.trim()) { form.problem.value = 'Say why, such as ill or on holiday.'; return }
  if (!(await form.submit(() => post('/api/bookings/stand-ins', { resource: who.value, from: from.value, to: to.value, changes, away: block.value ? reason.value : null })))) return
  toast(changes.length === 1 ? 'One booking went over' : `${changes.length} bookings went over`)
  await client.invalidateQueries({ queryKey: ['bookings'] })
}
</script>

<template>
  <PageHeader title="Find a stand-in" note="Somebody is away. See who is free for each of their bookings, and hand them over in one go." />
  <div class="mb-6 grid max-w-3xl gap-4 sm:grid-cols-3">
    <FormField v-slot="x" label="Who is away?"><LinkInput :id="x.id" v-model="who" link-to="bookings.resource" /></FormField>
    <FormField v-slot="x" label="From"><input :id="x.id" v-model="from" type="date" class="input" :min="today()" /></FormField>
    <FormField v-slot="x" label="Until"><input :id="x.id" v-model="to" type="date" class="input" :min="from" /></FormField>
  </div>
  <p v-if="error" role="alert" class="text-sm text-bad">{{ error.message }}</p>
  <p v-else-if="!ready" class="text-sm text-quiet">Choose a person first. It works for rooms and equipment too.</p>
  <USkeleton v-else-if="!data || (isFetching && !data)" class="h-40 max-w-3xl" aria-label="Loading" />
  <form v-else class="max-w-3xl space-y-5" @submit.prevent="save">
    <p v-if="!data.jobs.length" class="panel p-5 text-sm">{{ data.name }} has no bookings on these days.</p>
    <ul v-else class="panel divide-y divide-line px-4" aria-label="Bookings to hand over">
      <li v-for="j in data.jobs" :key="j.id" class="grid gap-3 py-3 text-sm sm:grid-cols-[1fr_16rem] sm:items-center">
        <div class="min-w-0"><RouterLink class="link font-medium" :to="`/r/bookings.${j.type}/${j.id}`">{{ j.title }}</RouterLink><p class="text-quiet">{{ j.about }}, {{ formatDate(j.date) }} at {{ j.time }}, {{ j.minutes }} minutes<span v-if="j.branch"> · {{ j.branch }}</span></p></div>
        <select v-if="j.options.length" v-model="chosen[j.id]" class="input" :aria-label="`Who takes over ${j.title}, ${j.time}`"><option value="">Leave it for now</option><option v-for="o in j.options" :key="o.id" :value="o.id">{{ o.name }}</option></select>
        <p v-else class="text-bad">Nobody else is free. Open the appointment to change its time or service, or to cancel it.</p>
      </li>
    </ul>
    <div v-if="can('bookings.day_off.create')" class="space-y-3">
      <label class="flex cursor-pointer items-start gap-3 text-sm"><input v-model="block" type="checkbox" class="mt-0.5" /><span><span class="font-medium">Take no new bookings for {{ data.name }} on these days</span><span v-if="open" class="block text-quiet">Possible once nothing is left on them.</span></span></label>
      <TextField v-if="block" v-model="reason" label="Why" maxlength="200" />
    </div>
    <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
    <UButton type="submit" :loading="form.busy.value" :disabled="!count && !block">{{ count === 1 ? 'Hand over 1 booking' : count ? `Hand over ${count} bookings` : 'Save' }}</UButton>
  </form>
</template>
