<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { get, post } from '../../core/api'
import { formatMoney } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { useRefresh, type Line } from './kit'

const props = defineProps<{ id: string; line: Line }>()
const emit = defineEmits<{ close: [] }>()
const refresh = useRefresh()
const form = useForm()
interface Purchase { price: string; rent: string; counts: string; pay: string }
const { data, error } = useQuery({ queryKey: ['rental', 'buy', props.line.id], staleTime: 0, gcTime: 0, retry: false, queryFn: () => get<Purchase>(`/api/rental/contracts/${props.id}/buy/${props.line.id}`) })
async function save() {
  if (!(await form.submit(() => post(`/api/rental/contracts/${props.id}/buy`, { hire: props.line.id, pay: data.value!.pay })))) return
  toast('The customer keeps it')
  await refresh()
  emit('close')
}
</script>

<template>
  <ModalDialog :title="`The customer keeps ${line.text}`" @close="emit('close')">
    <p v-if="error" role="alert" class="text-sm text-bad">{{ error.message }}</p>
    <USkeleton v-else-if="!data" class="h-24" aria-label="Loading" />
    <form v-else class="space-y-4" @submit.prevent="save">
      <dl class="space-y-1.5 text-sm tabular-nums">
        <div class="flex justify-between gap-3"><dt class="text-quiet">Price to keep it</dt><dd>{{ formatMoney(data.price) }}</dd></div>
        <div v-if="Number(data.counts)" class="flex justify-between gap-3"><dt class="text-quiet">From {{ formatMoney(data.rent) }} rent until now</dt><dd>{{ formatMoney(-Number(data.counts)) }}</dd></div>
        <div class="flex justify-between gap-3 border-t border-line pt-1.5 font-semibold"><dt>Left to pay</dt><dd>{{ formatMoney(data.pay) }}</dd></div>
      </dl>
      <p class="text-sm text-quiet">The rent for it stops now, and it is not for rent any more. This cannot be undone.</p>
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Sell it</UButton>
    </form>
  </ModalDialog>
</template>
