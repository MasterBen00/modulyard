<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import { formatDate } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import { newWith } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'

/** Times that are still free soon, and people who may like one. */
interface Guest { contact: string; name: string; phone: string | null; email: string | null; why: 'WAITING' | 'DUE'; last: string | null; everyDays: number | null }
const service = ref<string | null>(null)
const days = ref(3)
const { data, error } = useQuery({
  queryKey: computed(() => ['bookings', 'free-times', service.value, days.value]), enabled: computed(() => !!service.value), staleTime: 0,
  queryFn: () => get<{ days: { date: string; times: string[] }[]; guests: Guest[] }>(`/api/bookings/free-times?service=${service.value}&days=${days.value}`),
})
const total = computed(() => data.value?.days.reduce((n, d) => n + d.times.length, 0) ?? 0)
</script>

<template>
  <PageHeader title="Fill free times" note="What is still free soon, and who may like to come. Nobody gets a message from here: call or write to them yourself." />
  <div class="mb-6 grid max-w-2xl gap-4 sm:grid-cols-2">
    <FormField v-slot="x" label="Service"><LinkInput :id="x.id" v-model="service" link-to="bookings.service" where="kind!=CLASS" /></FormField>
    <FormField v-slot="x" label="Look at"><select :id="x.id" v-model.number="days" class="input"><option :value="1">Today</option><option :value="3">3 days</option><option :value="7">1 week</option><option :value="14">2 weeks</option></select></FormField>
  </div>
  <p v-if="error" role="alert" class="text-sm text-bad">{{ error.message }}</p>
  <p v-else-if="!service" class="text-sm text-quiet">Choose a service first.</p>
  <USkeleton v-else-if="!data" class="h-40" aria-label="Loading" />
  <div v-else class="grid gap-6 lg:grid-cols-2">
    <section class="panel p-4 text-sm" aria-label="Free times">
      <h2 class="font-semibold">{{ total === 1 ? '1 free time' : `${total} free times` }}</h2>
      <p v-if="!total" class="mt-2 text-quiet">Everything is booked, or closed.</p>
      <div v-for="d in data.days" :key="d.date" class="mt-3"><h3 class="font-medium">{{ formatDate(d.date) }}</h3><p class="mt-1 leading-6 text-quiet tabular-nums">{{ d.times.join(', ') }}</p></div>
    </section>
    <section class="panel p-4 text-sm" aria-label="People who may come">
      <h2 class="font-semibold">Who may like to come</h2>
      <p v-if="!data.guests.length" class="mt-2 text-quiet">Nobody is on the waiting list, and no regular customer is due.</p>
      <ul v-else class="mt-2 divide-y divide-line">
        <li v-for="g in data.guests" :key="g.contact" class="flex items-start justify-between gap-3 py-2.5">
          <div class="min-w-0"><RouterLink class="link font-medium" :to="`/r/contacts.contact/${g.contact}`">{{ g.name }}</RouterLink>
            <p class="text-quiet">{{ g.why === 'WAITING' ? 'On the waiting list' : `Comes about every ${g.everyDays} days, last on ${formatDate(g.last!)}` }}</p>
            <p class="flex flex-wrap gap-x-3"><a v-if="g.phone" class="link" :href="`tel:${g.phone}`">{{ g.phone }}</a><a v-if="g.email" class="link break-all" :href="`mailto:${g.email}`">{{ g.email }}</a></p></div>
          <RouterLink class="link shrink-0" :to="newWith('bookings.booking', { serviceId: service, contactId: g.contact }, { contactId: g.name })" :aria-label="`Book ${g.name}`">Book</RouterLink>
        </li>
      </ul>
    </section>
  </div>
</template>
