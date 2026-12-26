<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { post } from '../../core/api'
import { formatDate, today } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { days, useRefresh, type Away, type Balance } from './hr'

const props = defineProps<{ balances: Balance[] }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const form = useForm()
const values = ref({ leaveTypeId: props.balances.find((b) => Number(b.balance) > 0)?.typeId ?? props.balances[0]?.typeId ?? '', startsOn: today(), endsOn: today(), startsMidday: false, endsMidday: false, note: '' })
const type = computed(() => props.balances.find((b) => b.typeId === values.value.leaveTypeId))
const free = (b: Balance) => Number(b.balance) - Number(b.waiting)
const wish = computed(() => {
  const v = values.value
  const half = !!type.value?.halfDays
  return { leaveTypeId: v.leaveTypeId, startsOn: v.startsOn || null, endsOn: v.endsOn || null, startsMidday: half && v.startsMidday, endsMidday: half && v.endsMidday }
})
const { data: preview, error } = useQuery({
  queryKey: computed(() => ['hr', 'preview', wish.value]),
  queryFn: () => post<{ days: string; conflicts: Away[] }>('/api/hr/me/leave/preview', wish.value),
  enabled: computed(() => !!wish.value.leaveTypeId && !!wish.value.startsOn && !!wish.value.endsOn && wish.value.endsOn >= wish.value.startsOn), retry: false,
})
function moved() { if (values.value.endsOn < values.value.startsOn) values.value.endsOn = values.value.startsOn }
async function send() {
  if (!(await form.submit(() => post('/api/hr/me/leave', { ...wish.value, note: values.value.note || null })))) return
  toast('Sent. You will hear when it is answered.')
  await refresh()
  emit('close')
}
</script>

<template>
  <ModalDialog title="Ask for leave" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="send">
      <FormField v-slot="x" label="Kind of leave" :error="form.fields.value.leaveTypeId">
        <select :id="x.id" v-model="values.leaveTypeId" class="input"><option v-for="b in balances" :key="b.typeId" :value="b.typeId">{{ b.name }}{{ b.mayOverdraw ? '' : `, ${days(free(b))} free` }}</option></select>
      </FormField>
      <div class="grid grid-cols-2 gap-4">
        <TextField v-model="values.startsOn" label="First day" type="date" :error="form.fields.value.startsOn" @change="moved" />
        <TextField v-model="values.endsOn" label="Last day" type="date" :min="values.startsOn" :error="form.fields.value.endsOn" />
      </div>
      <div v-if="type?.halfDays" class="flex flex-wrap gap-x-6 gap-y-2 text-sm">
        <label class="flex items-center gap-2.5"><input v-model="values.startsMidday" type="checkbox" />Starts at midday</label>
        <label class="flex items-center gap-2.5"><input v-model="values.endsMidday" type="checkbox" />Ends at midday</label>
      </div>
      <FormField v-slot="x" label="Note" :error="form.fields.value.note"><textarea :id="x.id" v-model="values.note" class="input min-h-16" rows="2" /></FormField>
      <p aria-live="polite" class="text-sm" :class="error ? 'text-bad' : 'text-quiet'">{{ error ? error.message : preview ? `This takes ${days(preview.days)}.` : '' }}</p>
      <UAlert v-if="preview?.conflicts.length" color="warning" variant="subtle" icon="i-lucide-users" title="Others of your team are away too">
        <template #description><p v-for="c in preview.conflicts.slice(0, 5)" :key="c.day">{{ formatDate(c.day) }}: {{ c.names.join(', ') }}</p></template>
      </UAlert>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value" :disabled="!values.leaveTypeId">Send for approval</UButton>
    </form>
  </ModalDialog>
</template>
