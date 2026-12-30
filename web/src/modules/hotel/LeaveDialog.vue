<script setup lang="ts">
import { computed, ref } from 'vue'
import { post } from '../../core/api'
import { formatDate, formatMoney, today } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'

const props = defineProps<{ id: string; guest: string; departure: string; owes: string }>()
const emit = defineEmits<{ close: []; done: [] }>()
const early = computed(() => today() < props.departure)
const whole = ref(false)
const anyway = ref(false)
const form = useForm()
async function save() { if (await form.submit(() => post(`/api/hotel/stays/${props.id}/leave`, { whole: whole.value, anyway: anyway.value }))) emit('done') }
</script>

<template>
  <ModalDialog :title="`Check out ${guest}`" @close="emit('close')">
    <form class="space-y-4 text-sm" novalidate @submit.prevent="save">
      <p v-if="Number(owes) > 0">Still to pay for the whole stay: <span class="font-semibold">{{ formatMoney(owes) }}</span>. <RouterLink :to="`/r/hotel.reservation/${id}`" class="link" @click="emit('close')">Take the payment on the reservation</RouterLink></p>
      <p v-else-if="Number(owes) < 0" class="text-warning">They paid {{ formatMoney(String(-Number(owes))) }} too much. Give it back on the reservation.</p>
      <p v-else class="flex items-center gap-1.5"><UIcon name="i-lucide-check" class="size-4 text-success" />Everything is paid.</p>
      <fieldset v-if="early" class="space-y-2"><legend class="mb-1 font-medium">They booked until {{ formatDate(departure) }}</legend>
        <label class="flex gap-2"><input v-model="whole" type="radio" :value="false">Charge only the nights they were here</label><label class="flex gap-2"><input v-model="whole" type="radio" :value="true">Charge all nights they booked</label>
      </fieldset>
      <label v-if="form.problem.value || Number(owes) > 0" class="flex items-start gap-2"><input v-model="anyway" type="checkbox" class="mt-0.5"><span>They pay later<span class="block text-xs text-quiet">Send them an invoice, or their company.</span></span></label>
      <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <div class="flex justify-end gap-2"><UButton type="button" color="neutral" variant="outline" @click="emit('close')">Cancel</UButton><UButton type="submit" :loading="form.busy.value">Check out</UButton></div>
    </form>
  </ModalDialog>
</template>
