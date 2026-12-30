<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { get } from '../../core/api'
import { formatMoney, today } from '../../core/format'
import { newWith } from '../../core/records/types'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { BOARDS, many, nights, plus, type Offer } from './kit'

/** For the phone and the desk: days and people first, then every room and price that is free. */
const props = defineProps<{ arrival?: string; departure?: string; type?: string; room?: string; roomName?: string }>()
const emit = defineEmits<{ close: [] }>()
const router = useRouter()
const v = ref({ arrival: props.arrival ?? today(), departure: props.departure ?? plus(props.arrival ?? today(), 1), adults: '2', children: '0' })
const whole = (s: string) => (/^\d{1,3}$/.test(s.trim()) ? Number(s) : null)
const ready = computed(() => !!v.value.arrival && v.value.departure > v.value.arrival && !!whole(v.value.adults) && whole(v.value.children) !== null)
const { data, error, isFetching } = useQuery({
  queryKey: computed(() => ['hotel', 'offers', { ...v.value }]), enabled: ready, placeholderData: (d: Offer[] | undefined) => d,
  queryFn: () => get<Offer[]>(`/api/hotel/offers?arrival=${v.value.arrival}&departure=${v.value.departure}&adults=${whole(v.value.adults)}&children=${whole(v.value.children)}`),
})
const people = computed(() => (whole(v.value.adults) ?? 0) + (whole(v.value.children) ?? 0))
const offers = computed(() => (data.value ?? []).filter((o) => !props.type || o.type === props.type))
function move() { if (v.value.departure <= v.value.arrival && v.value.arrival) v.value.departure = plus(v.value.arrival, 1) }
function choose(o: Offer, p: Offer['plans'][number]) {
  emit('close')
  const labels: Record<string, string> = { typeId: o.name, planId: p.name }
  if (props.room) labels.roomId = props.roomName ?? ''
  void router.push(newWith('hotel.reservation', { arrival: v.value.arrival, departure: v.value.departure, adults: String(whole(v.value.adults)), children: String(whole(v.value.children)), typeId: o.type, planId: p.plan, ...(props.room ? { roomId: props.room } : {}) }, labels))
}
</script>

<template>
  <ModalDialog :title="roomName ? `New reservation, room ${roomName}` : 'New reservation'" wide @close="emit('close')">
    <div class="grid grid-cols-2 gap-3 sm:grid-cols-4">
      <TextField v-model="v.arrival" label="Arrival" type="date" @change="move" /><TextField v-model="v.departure" label="Departure" type="date" :min="v.arrival" />
      <TextField v-model="v.adults" label="Adults" inputmode="numeric" /><TextField v-model="v.children" label="Children" inputmode="numeric" />
    </div>
    <p v-if="error" role="alert" class="mt-4 text-sm text-bad">{{ error.message }}</p>
    <p v-else-if="!ready" class="mt-4 text-sm text-quiet">Enter the days and how many people come.</p>
    <USkeleton v-else-if="!data" class="mt-4 h-40 w-full" aria-label="Loading" />
    <ul v-else class="mt-4 divide-y divide-line text-sm" :aria-busy="isFetching">
      <li v-for="o in offers" :key="o.type" class="py-3">
        <p class="flex flex-wrap items-baseline justify-between gap-2"><span class="font-medium">{{ o.name }}</span><span class="text-xs" :class="o.left > 0 ? 'text-quiet' : 'text-bad'">{{ o.left > 0 ? `${many(o.left, 'room')} free` : 'Fully booked' }}</span></p>
        <p v-if="people > o.most" class="text-xs text-warning">For at most {{ many(o.most, 'person', 'people') }}</p>
        <ul class="mt-2 space-y-2">
          <li v-for="p in o.plans" :key="p.plan" class="flex flex-wrap items-center justify-between gap-x-4 gap-y-1 rounded-md border border-line px-3 py-2">
            <span class="min-w-0 flex-1 basis-48">{{ p.name }}<span class="block text-xs text-quiet">{{ p.why ?? [BOARDS[p.board], p.freeDays === null ? 'never free to cancel' : `free to cancel until ${many(p.freeDays, 'day')} before`].join(', ') }}</span></span>
            <span class="text-right tabular-nums"><span class="font-semibold">{{ formatMoney(p.total) }}</span><span class="block text-xs text-quiet">{{ many(nights(v.arrival, v.departure), 'night') }}, {{ formatMoney(p.night) }} each</span></span>
            <UButton size="sm" :color="p.why || o.left < 1 ? 'neutral' : 'primary'" :variant="p.why || o.left < 1 ? 'outline' : 'solid'" :disabled="o.left < 1 && !room" :aria-label="`Choose ${o.name}, ${p.name}`" @click="choose(o, p)">Choose</UButton>
          </li>
        </ul>
        <p v-if="!o.plans.length" class="mt-1 text-xs text-quiet">No price plan has a price for this room type.</p>
      </li>
      <li v-if="!offers.length" class="py-3 text-quiet">There are no room types yet. <RouterLink to="/r/hotel.room_type" class="link">Add room types</RouterLink></li>
    </ul>
  </ModalDialog>
</template>
