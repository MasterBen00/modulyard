<script setup lang="ts">
import { computed, ref } from 'vue'
import { useQuery } from '@tanstack/vue-query'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import * as money from './money'
import PinForm from './PinForm.vue'
import SumsList from './SumsList.vue'
import { amount, ask, cashierId, closeShift, online, shift, waiting } from './till'
import type { ShiftSums } from './types'

const emit = defineEmits<{ close: []; closed: [sums: ShiftSums, counted: string, name: string] }>()
const { data } = useQuery({ queryKey: ['till-sums', shift.value!.id], queryFn: () => ask<ShiftSums>('GET', `/api/pos/shifts/${shift.value!.id}/sums`), gcTime: 0 })
const counted = ref('')
const others = ref<Record<string, string>>({})
const note = ref('')
const cash = computed(() => money.typed(counted.value))
const outside = computed(() => data.value?.methods.filter((m) => m.kind === 'CARD' || m.kind === 'WALLET') ?? [])
const name = shift.value!.name
async function close(who: string, pin: string) {
  const counts = outside.value.flatMap((m) => { const c = money.typed(others.value[m.methodId] ?? ''); return c === null ? [] : [{ methodId: m.methodId, counted: c }] })
  emit('closed', await closeShift(who, pin, cash.value!, counts, note.value.trim()), cash.value!, name)
}
</script>

<template>
  <ModalDialog :title="`Close ${name}`" wide @close="emit('close')">
    <p v-if="!online" role="alert" class="mb-4 text-sm text-bad">Closing a shift needs a connection.</p>
    <p v-if="waiting.length" class="mb-4 rounded-lg bg-warning/10 p-3 text-sm">{{ waiting.length }} {{ waiting.length === 1 ? 'sale or cash movement was' : 'sales or cash movements were' }} not sent yet. They stay on this device and are added to this shift later.</p>
    <div class="grid gap-6 sm:grid-cols-2">
      <div><h3 class="mb-3 text-sm font-semibold">This shift</h3><SumsList v-if="data" :sums="data" hide-cash /><p class="mt-4 text-sm text-quiet">Count the drawer first. You see what should be in it afterwards.</p></div>
      <PinForm button="Close the shift" :first="cashierId" :disabled="!online || cash === null" :work="close">
        <TextField v-model="counted" label="Cash in the drawer" required autofocus inputmode="decimal" autocomplete="off" :error="counted && cash === null ? 'Enter an amount.' : undefined" />
        <TextField v-for="m in outside" :key="m.methodId" :model-value="others[m.methodId] ?? ''" :label="`${m.name} on the machine`" inputmode="decimal" autocomplete="off" :placeholder="amount(m.amount)" @update:model-value="others[m.methodId] = $event" />
        <TextField v-model="note" label="Note" autocomplete="off" maxlength="500" />
      </PinForm>
    </div>
  </ModalDialog>
</template>
