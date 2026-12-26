<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatMoney, formatNumber } from '../../core/format'
import { can } from '../../core/session'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { useRefresh, type Money } from './times'

const props = defineProps<{ id: string; title: string }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const form = useForm()
const { data } = useQuery({ queryKey: ['bookings', 'now', props.id], queryFn: () => get<{ late: boolean; keep: string; rule: string; later: number }>(`/api/bookings/${props.id}/now`) })
const { data: money } = useQuery({ queryKey: ['bookings', 'money', props.id], queryFn: () => get<Money>(`/api/bookings/${props.id}/money`) })
const reason = ref('')
const keepNothing = ref(false)
const later = ref(false)
const paid = computed(() => Number(money.value?.paid ?? 0))
async function cancel() {
  let count = 0
  if (!(await form.submit(async () => { count = (await post<{ count: number }>(`/api/bookings/${props.id}/cancel`, { reason: reason.value, keepNothing: keepNothing.value, later: later.value })).count }))) return
  toast(count > 1 ? `${count} bookings cancelled` : 'Booking cancelled')
  await refresh()
  emit('close')
}
</script>

<template>
  <ModalDialog :title="`Cancel ${title}?`" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="cancel">
      <p v-if="data" class="text-sm">{{ !data.late ? 'This is in time, so nothing is kept.' : paid ? `This is late. Of the ${formatMoney(money!.paid)} paid, ${formatNumber(data.keep)}% of the deposit is kept.` : 'This is late, but nothing was paid, so nothing is kept.' }}</p>
      <TextField v-model="reason" label="Why?" maxlength="500" :error="form.fields.value.reason" />
      <label v-if="data?.late && paid && can('bookings.rules.override')" class="flex items-center gap-2.5 text-sm"><input v-model="keepNothing" type="checkbox" />Keep nothing this time</label>
      <label v-if="data?.later" class="flex items-center gap-2.5 text-sm"><input v-model="later" type="checkbox" />Also cancel the {{ data.later }} later {{ data.later === 1 ? 'one' : 'ones' }} of this series</label>
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" color="error" :loading="form.busy.value">Cancel booking</UButton>
    </form>
  </ModalDialog>
</template>
