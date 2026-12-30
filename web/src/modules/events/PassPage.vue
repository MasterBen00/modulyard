<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { useRoute } from 'vue-router'
import { get } from '../../core/api'
import TicketCard from './TicketCard.vue'
import { clock, span } from './kit'

/** One ticket, for whoever holds it. */
interface Pass { company: string; zone: string; event: string; name: string; eventState: string; startsAt: string; endsAt: string; doorsAt: string | null; place: string | null; directions: string | null; rules: string | null; onlineLink: string | null; ticket: { code: string; name: string; kind: string; area: string | null; seat: string | null; state: string } }
const { company, code } = useRoute().params as { company: string; code: string }
const { data: p, error } = useQuery({ queryKey: ['open-pass', company, code], retry: false, queryFn: async () => { const x = await get<Pass>(`/api/open/events/${company}/pass/${encodeURIComponent(code)}`); document.title = `Your ticket, ${x.name}`; return x } })
const address = location.origin + location.pathname
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-md px-4 py-6 text-sm sm:py-12">
    <div v-if="error" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This ticket is not valid</h1><p class="mt-2 text-quiet">It may have been given to somebody else, which makes a new code. Ask the person who sent it to you.</p></div>
    <USkeleton v-else-if="!p" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <div v-else class="panel overflow-hidden"><div class="p-6 text-center"><p class="text-quiet">{{ p.company }}</p><h1 class="mt-1 text-xl font-semibold break-words">{{ p.name }}</h1><p class="mt-2">{{ span(p.startsAt, p.endsAt, p.zone) }}</p><p v-if="p.doorsAt" class="text-quiet">Doors open at {{ clock(p.doorsAt, p.zone) }}</p><p v-if="p.place">{{ p.place }}</p>
      <p v-if="p.eventState === 'CANCELLED'" class="mt-4 text-base font-medium">This event does not take place.</p><TicketCard v-else class="mt-5" :ticket="p.ticket" :address /></div>
      <div v-if="p.eventState !== 'CANCELLED' && p.ticket.state !== 'CANCELLED'" class="space-y-2 border-t border-line p-5"><p v-if="p.onlineLink"><a :href="p.onlineLink" target="_blank" rel="noopener noreferrer" class="link">Join online</a></p><p><a :href="`/api/open/events/${company}/show/${p.event}/calendar`" class="link">Put it in my calendar</a></p><p v-if="p.directions" class="whitespace-pre-line">{{ p.directions }}</p><p v-if="p.rules" class="whitespace-pre-line">{{ p.rules }}</p></div></div>
  </main>
</template>
