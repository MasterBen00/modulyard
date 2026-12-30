<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post, put, remove } from '../../../core/api'
import { formatMoment } from '../../../core/format'
import { attempt, toast } from '../../../core/ui/toast'

interface Mine { service: string | null; since: string | null; sends: boolean; readAt: string | null; error: string | null }
const client = useQueryClient()
const route = useRoute()
const router = useRouter()
const { data } = useQuery({ queryKey: ['own-calendar'], queryFn: () => get<Mine>('/api/own-calendar') })
const busy = ref(false)
const refresh = () => client.invalidateQueries({ queryKey: ['own-calendar'] })
async function run(work: () => Promise<unknown>, done?: string) {
  busy.value = true
  await attempt(work, done)
  await refresh()
  busy.value = false
}
const signIn = () => run(async () => { location.href = (await post<{ url: string }>('/api/own-calendar/sign-in')).url })
// The service sends the person back here.
onMounted(async () => {
  const { state, code, error } = route.query
  if (!state) return
  await router.replace({ query: {} })
  if (error || !code) toast('You did not give access to your calendar.', true)
  else await run(() => post('/api/own-calendar/signed-in', { state, code }), 'Your calendar is connected')
})
</script>

<template>
  <section v-if="data?.service || data?.since" class="panel p-5" aria-label="Your calendar">
    <h2 class="font-semibold">Your {{ data.service ?? 'calendar' }}</h2>
    <p class="mt-1 mb-3 text-sm text-quiet">Nobody books you while your calendar is busy. We keep only the times, never what an event is about, and look every ten minutes at the next 90 days.</p>
    <template v-if="data.since">
      <p v-if="data.error" role="alert" class="mb-3 text-sm text-bad">{{ data.error }}</p>
      <p class="mb-3 text-sm">{{ data.readAt ? `Last read ${formatMoment(data.readAt)}` : 'It is read for the first time in a moment.' }}</p>
      <label class="mb-3 flex items-center gap-3 text-sm"><input type="checkbox" class="size-4 accent-brand" :checked="data.sends" :disabled="busy" @change="run(() => put('/api/own-calendar', { sends: !data!.sends }), 'Saved')" />Write my appointments and meetings into it</label>
      <div class="flex flex-wrap gap-2">
        <UButton color="neutral" variant="outline" :loading="busy" @click="run(() => post('/api/own-calendar/now'), 'We look again now')">Look now</UButton>
        <UButton v-if="data.error" @click="signIn">Sign in again</UButton>
        <UButton color="neutral" variant="ghost" @click="run(() => remove('/api/own-calendar'), 'Disconnected')">Disconnect</UButton>
      </div>
    </template>
    <UButton v-else icon="i-lucide-calendar-sync" :loading="busy" @click="signIn">Connect my calendar</UButton>
  </section>
</template>
