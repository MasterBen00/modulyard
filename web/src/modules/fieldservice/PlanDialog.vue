<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatMoment, fromWallClock, today, toWallClock } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { PARTS, type Free } from './kit'

/** Who goes, and when. Free times that fit come first; another time can always be typed. */
const props = defineProps<{ visit: { id: string; number: string; minutes: number; worker: string | null; startsAt: string | null; wishOn: string | null; wishPart: string | null }; workers?: { id: string; name: string }[] }>()
const emit = defineEmits<{ close: []; done: [] }>()
const from = ref(props.visit.wishOn && props.visit.wishOn > today() ? props.visit.wishOn : today())
const part = ref(props.visit.wishPart ?? 'ANY')
const { data: times, error, isFetching } = useQuery({ queryKey: computed(() => ['fieldservice', 'times', props.visit.id, from.value, part.value]), queryFn: () => get<Free[]>(`/api/fieldservice/visits/${props.visit.id}/times?from=${from.value}&part=${part.value}`), enabled: computed(() => !!from.value) })
const { data: all } = useQuery({ queryKey: ['fieldservice', 'workers'], queryFn: () => get<{ id: string; label: string }[]>('/api/records/fieldservice.worker/options?search='), enabled: !props.workers })
const people = computed(() => props.workers ?? (all.value ?? []).map((w) => ({ id: w.id, name: w.label })))
const worker = ref(props.visit.worker ?? '')
const at = ref(toWallClock(props.visit.startsAt))
const minutes = ref(String(props.visit.minutes))
const form = useForm()
async function plan(who: string | null, when: string | null) {
  if (!(await form.submit(() => post(`/api/fieldservice/visits/${props.visit.id}/plan`, { workerId: who, startsAt: when, minutes: Number(minutes.value) || 0 })))) return
  toast(when ? `${props.visit.number} is planned for ${formatMoment(when)}` : `${props.visit.number} waits to be planned`)
  emit('done')
}
</script>

<template>
  <ModalDialog :title="`Plan ${visit.number}`" @close="emit('close')">
    <div class="space-y-5 text-sm">
      <p v-if="visit.wishOn" class="rounded-md bg-brand/10 p-3">The customer would like {{ formatDate(visit.wishOn) }}, {{ PARTS[visit.wishPart ?? 'ANY'] }}.</p>
      <section aria-label="Free times"><div class="grid grid-cols-2 gap-3"><TextField v-model="from" type="date" label="Free times from" :min="today()" /><FormField v-slot="x" label="Time of the day"><select :id="x.id" v-model="part" class="input"><option value="ANY">Any time</option><option value="MORNING">Morning</option><option value="AFTERNOON">Afternoon</option></select></FormField></div>
        <p v-if="error" role="alert" class="mt-3 text-bad">{{ error.message }}</p>
        <USkeleton v-else-if="!times" class="mt-3 h-32" aria-label="Loading" />
        <p v-else-if="!times.length" class="mt-3 text-quiet">Nobody has time in these two weeks. Choose a later day, or type a time below.</p>
        <ul v-else class="mt-3 max-h-64 divide-y divide-line overflow-y-auto rounded-md border border-line" :class="isFetching && 'opacity-60'"><li v-for="t in times" :key="t.worker + t.at"><button type="button" class="flex w-full items-center justify-between gap-3 px-3 py-2.5 text-left hover:bg-canvas" @click="plan(t.worker, t.at)"><span><span class="font-medium">{{ formatMoment(t.at) }}</span><span class="block text-quiet">{{ t.name }}{{ t.skilled ? '' : ', without the skills for it' }}</span></span><span v-if="t.km !== null" class="shrink-0 text-xs text-quiet">{{ t.km }} km away</span></button></li></ul>
      </section>
      <form class="space-y-4 border-t border-line pt-4" novalidate aria-label="Another time" @submit.prevent="plan(worker || null, fromWallClock(at))"><h3 class="font-semibold">Another time</h3>
        <FormField v-slot="x" label="Who goes" :error="form.fields.value.workerId"><select :id="x.id" v-model="worker" class="input"><option value="">Nobody yet</option><option v-for="w in people" :key="w.id" :value="w.id">{{ w.name }}</option></select></FormField>
        <div class="grid grid-cols-2 gap-3"><TextField v-model="at" type="datetime-local" label="Begins at" :error="form.fields.value.startsAt" /><TextField v-model="minutes" label="Minutes" inputmode="numeric" :error="form.fields.value.minutes" /></div>
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <div class="flex justify-end gap-2"><UButton v-if="visit.worker" type="button" color="neutral" variant="outline" @click="plan(null, null)">Take it off the plan</UButton><UButton type="submit" :disabled="!worker || !at" :loading="form.busy.value">Plan it</UButton></div>
      </form>
    </div>
  </ModalDialog>
</template>
