<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post, put, remove } from '../../../core/api'
import { formatMoment } from '../../../core/format'
import { here, switchOff, switchOn, whyNot } from '../../../core/push'
import { me } from '../../../core/session'
import { attempt } from '../../../core/ui/toast'

const props = defineProps<{ kinds: Record<string, string> }>()
interface Device { id: string; name: string; endpoint: string; createdAt: string; lastAt: string | null }
const client = useQueryClient()
const { data } = useQuery({ queryKey: ['push'], queryFn: async () => ({ ...(await get<{ key: string; devices: Device[] }>('/api/push')), here: await here() }) })
const about = useQuery({ queryKey: ['push', 'about'], queryFn: () => get<string[]>('/api/notifications/push') })
const busy = ref(false)
const problem = ref(whyNot())
const mine = computed(() => data.value?.devices.find((d) => d.endpoint === data.value?.here))

async function run(work: () => Promise<unknown>, done: string) {
  busy.value = true
  await attempt(work, done)
  problem.value = whyNot()
  await client.invalidateQueries({ queryKey: ['push'] })
  busy.value = false
}
const on = () => run(() => switchOn(data.value!.key), 'Notifications are on here')
const off = () => run(async () => { if (mine.value) await remove(`/api/push/${mine.value.id}`); await switchOff() }, 'Notifications are off here')
async function toggle(kind: string) {
  const now = about.data.value ?? []
  await run(() => put('/api/notifications/push', { about: now.includes(kind) ? now.filter((k) => k !== kind) : [...now, kind] }), 'Saved')
}
const kinds = computed(() => Object.entries(props.kinds))
</script>

<template>
  <section class="panel p-5" aria-label="Notifications on this device">
    <h2 class="font-semibold">Notifications from {{ me?.company?.name }} on your devices</h2>
    <p class="mt-1 mb-3 text-sm text-quiet">They also show while the app is closed. What they say can be seen on a locked screen.</p>
    <p v-if="problem && !mine" class="text-sm">{{ problem }}</p>
    <div v-else-if="data" class="flex flex-wrap gap-2">
      <UButton v-if="!mine" :loading="busy" @click="on">Switch on for this device</UButton>
      <template v-else><UButton color="neutral" variant="outline" :loading="busy" @click="off">Switch off for this device</UButton><UButton color="neutral" variant="ghost" @click="run(() => post(`/api/push/${mine!.id}/test`), 'Sent')">Try it</UButton></template>
    </div>
    <ul v-if="data?.devices.length" class="mt-3 divide-y divide-line text-sm">
      <li v-for="d in data.devices" :key="d.id" class="flex items-center justify-between gap-3 py-2"><span>{{ d.name }}<span class="block text-quiet">{{ d === mine ? 'This device' : `Since ${formatMoment(d.createdAt)}` }}</span></span><UButton v-if="d !== mine" color="neutral" variant="ghost" @click="run(() => remove(`/api/push/${d.id}`), 'Removed')">Remove</UButton></li>
    </ul>
    <fieldset v-if="data?.devices.length" class="mt-3"><legend class="mb-1 text-sm font-medium">Tell me when</legend>
      <label v-for="[kind, title] in kinds" :key="kind" class="flex items-center gap-3 py-1 text-sm"><input type="checkbox" class="size-4 accent-brand" :checked="about.data.value?.includes(kind)" :disabled="!about.data.value" @change="toggle(kind)" />{{ title }}</label>
    </fieldset>
  </section>
</template>
