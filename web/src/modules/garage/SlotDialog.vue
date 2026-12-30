<script setup lang="ts">
import { ref } from 'vue'
import { post, remove } from '../../core/api'
import { fromWallClock, toWallClock } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import type { Bay, Named } from './kit'

/** A car on a lift: where, from when, how long, and who works on it. */
const props = defineProps<{ entry: { id: string | null; job: string; number: string; car: string; bay: string; startsAt: string | null; minutes: number; person: string | null; waits: boolean; note: string | null }; bays: Bay[]; people: Named[] }>()
const emit = defineEmits<{ close: []; done: [] }>()
const form = useForm()
const s = props.entry
const v = ref({ bay: s.bay, at: toWallClock(s.startsAt), minutes: String(s.minutes), person: s.person ?? '', waits: s.waits, note: s.note ?? '' })
async function save() {
  const from = fromWallClock(v.value.at)
  const minutes = Number(v.value.minutes)
  const until = from && minutes > 0 ? new Date(new Date(from).getTime() + minutes * 60_000).toISOString() : from
  if (!(await form.submit(() => post('/api/garage/slots', { id: s.id, job: s.job, bay: v.value.bay || null, startsAt: from, endsAt: until, person: v.value.person || null, waits: v.value.waits, note: v.value.note.trim() || null })))) return
  toast(`${s.number} is planned`)
  emit('done')
}
async function off() { await attempt(() => remove(`/api/garage/slots/${s.id}`), `${s.number} is off the plan`); emit('done') }
</script>

<template>
  <ModalDialog :title="`${s.number}, ${s.car}`" @close="emit('close')">
    <form class="space-y-4 text-sm" novalidate @submit.prevent="save">
      <FormField v-slot="x" label="Lift or place" :error="form.fields.value.bay"><select :id="x.id" v-model="v.bay" class="input"><option value="">Choose</option><option v-for="b in bays" :key="b.id" :value="b.id" :disabled="b.outOfUse">{{ b.name }}{{ b.outOfUse ? ', out of use' : '' }}</option></select></FormField>
      <div class="grid grid-cols-2 gap-3"><TextField v-model="v.at" type="datetime-local" label="Begins at" :error="form.fields.value.startsAt" /><TextField v-model="v.minutes" label="Minutes" inputmode="numeric" :error="form.fields.value.endsAt" /></div>
      <FormField v-slot="x" label="Who works on it" :error="form.fields.value.person"><select :id="x.id" v-model="v.person" class="input"><option value="">Nobody yet</option><option v-for="p in people" :key="p.id" :value="p.id">{{ p.name }}</option></select></FormField>
      <label class="flex items-center gap-2"><input v-model="v.waits" type="checkbox">The customer waits here</label>
      <TextField v-model="v.note" label="Note" maxlength="300" />
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <div class="flex justify-end gap-2"><UButton v-if="s.id" type="button" color="neutral" variant="outline" @click="off">Take it off the plan</UButton><UButton type="submit" :loading="form.busy.value">Plan it</UButton></div>
    </form>
  </ModalDialog>
</template>
