<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { get, put } from '../../core/api'
import { attempt } from '../../core/ui/toast'

const client = useQueryClient()
const { data } = useQuery({ queryKey: ['subscriptions', 'income'], queryFn: () => get<{ active: boolean }>('/api/subscriptions/income') })
async function save(active: boolean) {
  await attempt(() => put('/api/subscriptions/income', { active }), 'Saved')
  await client.invalidateQueries({ queryKey: ['subscriptions', 'income'] })
}
</script>

<template>
  <section v-if="data" class="panel mt-6 max-w-2xl p-5 sm:p-6" aria-label="Income">
    <label class="flex items-start gap-2.5 text-sm">
      <input type="checkbox" class="mt-0.5" :checked="data.active" @change="save(($event.target as HTMLInputElement).checked)" />
      <span><span class="font-medium">Count income over the time it is for</span><span class="block text-quiet">After each month, what was paid for later days moves out of income, and comes back when these days have passed. Without this, a yearly invoice is income on its first day. When you switch it off, all that still waits becomes income after this month. This is saved at once.</span></span>
    </label>
    <RouterLink to="/reports/subscriptions.ahead" class="link mt-3 inline-block text-sm">See what is paid for later</RouterLink>
  </section>
</template>
