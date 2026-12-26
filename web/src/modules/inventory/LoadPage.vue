<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'

/** What is delivered last goes in first, so nobody has to unpack at the first stop. */
interface Stop { delivery: string; stop: number; number: string; to: string | null; goods: string | null; loaded: boolean }
const route = useRoute(), router = useRouter(), client = useQueryClient()
const key = ['inventory', 'load', String(route.params.id)]
const { data, error } = useQuery({ queryKey: key, queryFn: () => get<{ number: string; vehicle: string | null; state: string; stops: Stop[] }>(`/api/inventory/docks/${route.params.id}`), refetchInterval: 10_000 })
const left = computed(() => (data.value?.stops ?? []).filter((s) => !s.loaded).length)
const tick = (stop: Stop, loaded: boolean) => attempt(async () => {
  await post(`/api/inventory/docks/${route.params.id}/load`, { delivery: stop.delivery, loaded })
  await client.invalidateQueries({ queryKey: key })
})
const finish = () => attempt(async () => {
  await post(`/api/records/inventory.dock_visit/${route.params.id}/actions/finish`)
  await router.push('/inventory/docks')
})
</script>

<template>
  <PageHeader title="Load the vehicle" :note="data ? `${data.number}${data.vehicle ? `, ${data.vehicle}` : ''}. From the back to the doors: the last stop goes in first.` : ''" :back="{ to: '/inventory/docks', title: 'Loading doors' }" />
  <p v-if="error" role="alert" class="text-sm text-bad">{{ error.message }}</p>
  <div v-else-if="data" class="max-w-xl space-y-4">
    <ol class="panel divide-y divide-line">
      <li v-for="s in data.stops" :key="s.delivery">
        <label class="flex min-h-14 cursor-pointer items-center gap-4 px-4 py-3"><input type="checkbox" class="size-6 shrink-0" :checked="s.loaded" @change="tick(s, ($event.target as HTMLInputElement).checked)" /><span class="min-w-0 flex-1"><span class="font-medium">{{ s.stop }}. {{ s.to ?? s.number }}</span><span class="block text-sm text-quiet">{{ s.number }}<template v-if="s.goods">: {{ s.goods }}</template></span></span><RouterLink class="link text-sm" :to="`/r/inventory.delivery/${s.delivery}`" :aria-label="`Open ${s.number}`">Open</RouterLink></label>
      </li>
    </ol>
    <p aria-live="polite" class="text-sm text-quiet">{{ left ? `${left} still to load` : 'Everything is in.' }}</p>
    <UButton :disabled="left > 0" @click="finish">It left</UButton>
  </div>
</template>
