<script setup lang="ts">
import { computed } from 'vue'
import { qrPath } from '../../core/ui/qr'
import { what } from './kit'

/** One ticket on a phone, with a code that the door can read from the screen. */
const props = defineProps<{ ticket: { code: string | null; name: string; kind: string; area: string | null; seat: string | null; state: string }; address: string }>()
const code = computed(() => (props.ticket.code ? qrPath(props.address) : null))
</script>

<template>
  <div class="text-center"><svg v-if="code && ticket.state !== 'CANCELLED'" :viewBox="`0 0 ${code.size} ${code.size}`" class="mx-auto w-full max-w-56 rounded bg-white" role="img" :aria-label="`QR code of the ticket for ${ticket.name}`"><path :d="code.path" fill="#000" /></svg>
    <p class="mt-3 text-base font-medium break-words" :class="ticket.state === 'CANCELLED' && 'line-through'">{{ ticket.name }}</p><p>{{ what(ticket) }}</p><p v-if="ticket.code" class="text-quiet tabular-nums">{{ ticket.code }}</p><p v-if="ticket.state === 'USED'" class="text-quiet">Used at the door</p><p v-if="ticket.state === 'CANCELLED'" class="font-medium">Cancelled</p></div>
</template>
