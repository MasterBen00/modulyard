<script setup lang="ts">
import { computed, ref } from 'vue'
import { post } from '../../core/api'
import { attempt } from '../../core/ui/toast'
import { count, isLink } from './text'
import type { Choice } from './types'

const props = defineProps<{ sessions: Choice[]; active: boolean; at: string }>()
const emit = defineEmits<{ changed: [] }>()
const mine = computed(() => props.sessions.some((s) => s.mine === 'BOOKED' && !s.past))
const busy = ref('')
const states = { BOOKED: 'You have a place', CAME: 'You were there', MISSED: 'You missed it' }
async function act(s: Choice, leave: boolean) {
  busy.value = s.id
  await attempt(() => post(`${props.at}/sessions/${s.id}${leave ? '/leave' : ''}`), leave ? 'Your place is free again' : 'You have a place')
  // Also when it did not work: somebody else may have taken the last place.
  emit('changed')
  busy.value = ''
}
</script>

<template>
  <section aria-label="Dates">
    <h3 class="mb-2 text-sm font-semibold">Dates</h3>
    <ul v-if="sessions.length" class="divide-y divide-line rounded-lg border border-line text-sm">
      <li v-for="s in sessions" :key="s.id" class="flex flex-wrap items-center justify-between gap-3 p-4">
        <div class="min-w-0"><p class="font-medium">{{ s.when }}<span class="font-normal text-quiet">, {{ s.minutes }} minutes</span></p>
          <p class="break-words text-quiet">{{ s.kind === 'ONLINE' ? 'Online' : s.place }}<template v-if="!s.past && !s.mine">, {{ s.free ? `${count(s.free, 'place')} left` : 'full' }}</template></p>
          <p v-if="s.link && s.kind === 'ONLINE' && isLink(s.link)" class="break-all"><a :href="s.link" target="_blank" rel="noopener noreferrer" class="link">{{ s.link }}</a></p>
          <p v-if="s.mine" class="mt-1 flex items-center gap-1.5 font-medium" :class="s.mine === 'MISSED' ? 'text-bad' : 'text-success'"><UIcon :name="s.mine === 'MISSED' ? 'i-lucide-circle-x' : 'i-lucide-circle-check'" class="size-4" />{{ s.past && s.mine === 'BOOKED' ? 'Over. The trainer still has to say who came' : states[s.mine] }}</p>
        </div>
        <template v-if="active && !s.past">
          <UButton v-if="s.mine === 'BOOKED'" color="neutral" variant="outline" :loading="busy === s.id" :aria-label="`Give up my place on ${s.when}`" @click="act(s, true)">Give up my place</UButton>
          <UButton v-else-if="s.free" :color="mine ? 'neutral' : 'primary'" :variant="mine ? 'outline' : 'solid'" :loading="busy === s.id" :aria-label="`${mine ? 'Change to' : 'Choose'} ${s.when}`" @click="act(s, false)">{{ mine ? 'Change to this' : 'Choose' }}</UButton>
        </template>
      </li>
    </ul>
    <p v-else class="text-sm text-quiet">There is no date yet. Your trainer plans them, so look again later.</p>
  </section>
</template>
