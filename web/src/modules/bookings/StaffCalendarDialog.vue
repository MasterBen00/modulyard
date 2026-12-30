<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { get, post } from '../../core/api'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'

defineEmits<{ close: [] }>()
const path = '/api/bookings/calendar-feed'
const key = ['bookings', 'calendar-feed']
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: key, queryFn: () => get<{ madeAt: string | null }>(path) })
const form = useForm()
const address = ref('')
async function make() {
  await form.submit(async () => {
    address.value = (await post<{ address: string }>(path)).address
    await client.invalidateQueries({ queryKey: key })
  })
}
async function revoke() {
  await form.submit(async () => {
    await post(path + '/revoke')
    address.value = ''
    await client.invalidateQueries({ queryKey: key })
  })
}
</script>

<template>
  <ModalDialog title="Subscribe to my bookings" @close="$emit('close')">
    <div class="space-y-4 text-sm">
      <p>Your calendar app can subscribe using this private address. It shows your appointment times without customer details.</p>
      <p v-if="error || form.problem.value" role="alert" class="text-bad">{{ error?.message || form.problem.value }}</p>
      <label v-if="address" class="block space-y-1">
        <span>Private calendar address</span>
        <input :value="address" class="input w-full" readonly @focus="($event.target as HTMLInputElement).select()" />
      </label>
      <p v-if="data?.madeAt">Creating a new address stops the previous subscription.</p>
      <div v-if="data" class="flex flex-wrap gap-2">
        <UButton :loading="form.busy.value" @click="make">{{ data.madeAt ? 'Replace address' : 'Create address' }}</UButton>
        <UButton v-if="data.madeAt" color="neutral" variant="outline" :disabled="form.busy.value" @click="revoke">Revoke address</UButton>
      </div>
    </div>
  </ModalDialog>
</template>
