<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate } from '../../core/format'
import { newWith, type Rec, type RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt } from '../../core/ui/toast'
import RunningBill from '../accounting/RunningBill.vue'

const props = defineProps<{ type: RecordType; record: Rec }>()
interface About { visits: number; missed: number; cancelled: number; last: string | null; averageStars: string | null; profile: string | null; likes: string | null; diet: string | null; note: string | null; important: boolean; latest: { id: string; date: string; time: string; people: number; state: string; food: number | null }[]; others: { name: string; tables: string[]; seats: number; area: string | null }[] }
const client = useQueryClient()
const { data } = useQuery({ queryKey: computed(() => ['side', 'reservation', props.record.id]), queryFn: () => get<About>(`/api/restaurant/reservations/${props.record.id}`) })
const states: Record<string, string> = { BOOKED: 'booked', CONFIRMED: 'confirmed', SEATED: 'at the table', DONE: 'came', NO_SHOW: 'did not come', CANCELLED: 'cancelled' }
const busy = ref(false)
async function move(tables: string[]) {
  busy.value = true
  if (await attempt(() => post(`/api/restaurant/reservations/${props.record.id}/tables`, { tables }), 'Moved')) await Promise.all([['record'], ['side'], ['restaurant'], ['list']].map((queryKey) => client.invalidateQueries({ queryKey })))
  busy.value = false
}
const deposit = computed(() => Number(props.record.values.deposit ?? 0) > 0)
</script>

<template>
  <section v-if="data && (record.values.channel !== 'WALK_IN' || data.profile)" class="panel p-4 text-sm" aria-label="About the guest">
    <h2 class="flex items-center gap-2 font-semibold">About the guest<UIcon v-if="data.important" name="i-lucide-star" class="size-4 text-warning" aria-label="Very important guest" /></h2>
    <p class="mt-2">{{ data.visits ? `Was here ${data.visits} ${data.visits === 1 ? 'time' : 'times'}, last on ${formatDate(data.last)}.` : 'Comes for the first time.' }}<span v-if="data.missed" class="text-bad"> Did not come {{ data.missed }} {{ data.missed === 1 ? 'time' : 'times' }}.</span><template v-if="data.averageStars"> Gives {{ Number(data.averageStars) }} of 5 stars.</template></p>
    <dl v-if="data.diet || data.likes || data.note" class="mt-2 space-y-1"><div v-for="[k, t] in [['Diet', data.diet], ['Likes', data.likes], ['Note', data.note]].filter((x) => x[1])" :key="k!"><dt class="inline text-quiet">{{ k }}: </dt><dd class="inline break-words">{{ t }}</dd></div></dl>
    <RouterLink v-if="data.profile" :to="`/r/restaurant.guest/${data.profile}`" class="link mt-2 inline-block">Guest profile</RouterLink>
    <RouterLink v-else-if="can('restaurant.guest.create')" :to="newWith('restaurant.guest', { contactId: String(record.values.contactId) }, { contactId: record.labels.contactId ?? '' })" class="link mt-2 inline-block">Write down what they like</RouterLink>
    <ul v-if="data.latest.length" class="mt-3 space-y-1 border-t border-line pt-3"><li v-for="l in data.latest" :key="l.id"><RouterLink :to="`/r/restaurant.reservation/${l.id}`" class="link">{{ formatDate(l.date) }} {{ l.time }}</RouterLink>, {{ l.people }} people, {{ states[l.state] }}</li></ul>
  </section>
  <section v-if="data?.others.length && can('restaurant.reservation.edit')" class="panel p-4 text-sm" aria-label="Other free tables">
    <h2 class="font-semibold">Other free tables</h2>
    <div class="mt-2 flex flex-wrap gap-2"><UButton v-for="o in data.others" :key="o.tables.join()" size="sm" color="neutral" variant="outline" :disabled="busy" :aria-label="`Move to ${o.name}, ${o.seats} seats`" @click="move(o.tables)">{{ o.name }}<span class="text-xs text-quiet">{{ o.seats }}</span></UButton></div>
  </section>
  <RunningBill v-if="deposit" type="restaurant.reservation" :id="record.id" title="Deposit" empty="Nothing is charged. A deposit is taken off the bill, or kept when they do not come." />
</template>
