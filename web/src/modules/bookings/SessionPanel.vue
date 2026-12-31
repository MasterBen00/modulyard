<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { records } from '../../core/records/client'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can, canAll, me } from '../../core/session'
import { attempt } from '../../core/ui/toast'
import RepeatDialog from './RepeatDialog.vue'
import { useRefresh } from './times'

/** Who comes to this class, with one click to check them in. */
const props = defineProps<{ type: RecordType; record: Rec }>()
const refresh = useRefresh()
const repeating = ref(false)
const { data } = useQuery({ queryKey: computed(() => ['bookings', 'people', props.record.id]), queryFn: () => records('bookings.booking').find({ filters: [{ field: 'sessionId', operator: 'is', value: props.record.id }], size: 200 }), enabled: computed(() => can('bookings.booking.view')) })
const people = computed(() => data.value?.rows.filter((r) => r.values.state !== 'CANCELLED') ?? [])
const planned = computed(() => props.record.values.state === 'PLANNED' && !props.record.archived)
const add = computed(() => newWith('bookings.booking', { serviceId: props.record.values.serviceId, sessionId: props.record.id }, { serviceId: props.record.labels.serviceId ?? '', sessionId: props.record.values.name as string }))
const states: Record<string, string> = { ARRIVED: 'Here', DONE: 'Finished', NO_SHOW: 'Did not come' }
// Somebody who changes only the own bookings checks in the people of the own classes.
const mine = (p: Rec) => can('bookings.booking.edit') && (canAll('bookings.booking.edit') || me.value?.permissions['bookings.booking.edit'] !== 'OWN' || p.values.ownerId === me.value?.userId)
const here = async (id: string) => { if (await attempt(() => records('bookings.booking').act(id, 'arrive'), 'Checked in')) await refresh() }
</script>

<template>
  <section class="panel p-4 text-sm" aria-label="People in this class">
    <div class="flex items-baseline justify-between gap-3"><h2 class="font-semibold">People</h2><span class="text-quiet tabular-nums">{{ record.values.booked ?? 0 }} of {{ record.values.capacity }} places</span></div>
    <ul v-if="people.length" class="mt-2 divide-y divide-line">
      <li v-for="p in people" :key="p.id" class="flex items-center justify-between gap-3 py-2"><RouterLink :to="`/r/bookings.booking/${p.id}`" class="min-w-0 break-words hover:underline">{{ p.labels.contactId }}<span v-if="Number(p.values.people) > 1" class="text-quiet">, {{ p.values.people }} people</span></RouterLink><UButton v-if="p.values.state === 'BOOKED' && mine(p)" size="sm" color="neutral" variant="outline" :aria-label="`Check in ${p.labels.contactId}`" @click="here(p.id)">Check in</UButton><span v-else class="text-quiet">{{ states[p.values.state ?? ''] ?? '' }}</span></li>
    </ul>
    <p v-else class="mt-2 text-quiet">Nobody has booked yet.</p>
    <div v-if="planned" class="mt-3 flex flex-wrap gap-2"><UButton v-if="can('bookings.booking.create')" color="neutral" variant="outline" icon="i-lucide-plus" :to="add">Add someone</UButton><UButton v-if="type.canCreate" color="neutral" variant="outline" icon="i-lucide-repeat" @click="repeating = true">Repeat</UButton></div>
  </section>
  <RepeatDialog v-if="repeating" :id="record.id" type="session" @close="repeating = false" />
</template>
