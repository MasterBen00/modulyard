<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { get, post, remove } from '../../core/api'
import { formatMoment } from '../../core/format'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'
import CopyAddress from './CopyAddress.vue'

const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['crm', 'calendar'], queryFn: () => get<{ madeAt: string | null }>('/api/crm/calendar') })
const address = ref('')
const again = () => client.invalidateQueries({ queryKey: ['crm', 'calendar'] })
async function make() {
  if (await attempt(async () => { address.value = (await post<{ address: string }>('/api/crm/calendar')).address })) await again()
}
async function drop() {
  if (await attempt(() => remove('/api/crm/calendar'), 'The address no longer works')) { address.value = ''; await again() }
}
</script>

<template>
  <PageHeader title="Calendar address" note="See your calls, meetings and next steps in the calendar app you already use." />
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-40 max-w-2xl rounded-xl" aria-label="Loading" />
  <section v-else class="panel max-w-2xl space-y-4 p-5 text-sm sm:p-6">
    <template v-if="address">
      <p class="font-medium">Copy this address now. It is shown only once.</p>
      <CopyAddress :address label="Your calendar address" />
      <p>In your calendar app, choose to add a calendar from a web address, often called “From URL” or “Subscribe”, and paste it there.</p>
    </template>
    <p v-else-if="data.madeAt">You have an address since {{ formatMoment(data.madeAt) }}. Lost it? Make a new one, and the old one stops working.</p>
    <p v-else>You get a secret address that shows only what is yours. Changes made here appear in your calendar when that app looks again, which can take some hours.</p>
    <p class="text-quiet">Anyone who has the address can read these plans, so do not share it.</p>
    <div class="flex flex-wrap gap-2">
      <UButton :color="data.madeAt ? 'neutral' : 'primary'" :variant="data.madeAt ? 'outline' : 'solid'" @click="make">{{ data.madeAt ? 'Make a new address' : 'Make my address' }}</UButton>
      <UButton v-if="data.madeAt" color="neutral" variant="outline" @click="drop">Stop the address</UButton>
    </div>
  </section>
</template>
