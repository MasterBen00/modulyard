<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatMoment, formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'

const mailStates = { HELD: 'Held', WAITING: 'Waiting to send', SENDING: 'Sending', SENT: 'Sent', SKIPPED: 'Skipped', FAILED: 'Failed', UNSURE: 'Delivery uncertain' } as const
interface View {
  people: Record<string, number>
  steps: { id: string; name: string; kind: string; here: number; passed: number; yes: number; no: number }[]
  latest: { contact: string; name: string; state: string; step: string | null; dueAt: string | null; reason: string | null; mailState: keyof typeof mailStates | null; mailNote: string | null }[]
}
const props = defineProps<{ type: RecordType; record: Rec }>()
const { data } = useQuery({ queryKey: computed(() => ['marketing-journey', props.record.id, props.record.version]), queryFn: () => get<View>(`/api/m/marketing/journeys/${props.record.id}`), refetchInterval: 15_000 })
const icons: Record<string, string> = { MAIL: 'i-lucide-mail', WAIT: 'i-lucide-hourglass', IF: 'i-lucide-git-fork', TELL: 'i-lucide-bell', END: 'i-lucide-flag' }
const states = { ON_WAY: 'On the way', GOAL: 'Reached the goal', DONE: 'Got to the end', LEFT: 'Left', BEFORE: 'Were there before the start' } as const
const lines = computed(() => props.record.values.steps as { id: string; otherwise: string | null; nextStep: string | null }[])
const line = (id: string) => lines.value.find((l) => l.id === id)
</script>

<template>
  <section v-if="data" class="panel p-5 text-sm sm:p-6" aria-label="The way">
    <dl v-if="record.values.state !== 'DRAFT'" class="mb-5 grid grid-cols-2 gap-x-4 gap-y-3"><div v-for="(title, key) in states" v-show="key !== 'BEFORE' || data.people.BEFORE" :key="key"><dt class="text-quiet">{{ title }}</dt><dd class="text-xl font-semibold tabular-nums">{{ formatNumber(data.people[key] ?? 0) }}</dd></div></dl>
    <ol class="relative space-y-3 before:absolute before:top-4 before:bottom-4 before:left-[17px] before:w-px before:bg-line">
      <li v-for="s in data.steps" :key="s.id" class="relative flex items-start gap-3">
        <span class="grid size-9 shrink-0 place-items-center rounded-full border border-line bg-panel"><UIcon :name="icons[s.kind]!" class="size-4 text-brand" /></span>
        <div class="min-w-0 flex-1 rounded-lg border border-line px-3 py-2">
          <p class="flex flex-wrap justify-between gap-x-3"><span class="font-medium break-words">{{ s.name }}</span><span v-if="s.here" class="rounded-full bg-raised px-2 text-xs leading-5 font-medium">{{ formatNumber(s.here) }} here now</span></p>
          <p v-if="s.kind === 'IF'" class="text-quiet">Yes: {{ formatNumber(s.yes) }}{{ line(s.id)?.nextStep ? `, to "${line(s.id)!.nextStep}"` : '' }}. No: {{ formatNumber(s.no) }}, to "{{ line(s.id)?.otherwise }}".</p>
          <p v-else class="text-quiet">{{ formatNumber(s.passed) }} came through<template v-if="line(s.id)?.nextStep">, then to "{{ line(s.id)!.nextStep }}"</template></p>
        </div>
      </li>
    </ol>
    <template v-if="data.latest.length">
      <h2 class="mt-6 mb-2 font-semibold">People</h2>
      <ul class="divide-y divide-line">
        <li v-for="p in data.latest" :key="p.contact" class="flex flex-wrap justify-between gap-x-4 py-2">
          <RouterLink :to="`/r/contacts.contact/${p.contact}`" class="link min-w-0 break-words">{{ p.name }}</RouterLink>
          <div class="text-quiet">
            <p>{{ p.step ? `${p.step}, ${formatMoment(p.dueAt!)}` : (p.reason ?? states[p.state as keyof typeof states]) }}</p>
            <p v-if="p.mailState">Latest mail · {{ mailStates[p.mailState] }}<span v-if="p.mailNote">. {{ p.mailNote }}</span></p>
          </div>
        </li>
      </ul>
    </template>
  </section>
</template>
