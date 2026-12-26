<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { useForm } from '../../core/ui/form'

/** A place that is kept for someone from the waiting list. */
interface Offer { company: string; service: string; when: string; people: number; price: string | null; deposit: string | null }
const base = `/api/open/bookings/offer/${encodeURIComponent(useRoute().params.token as string)}`
const { data, error } = useQuery({ queryKey: ['open', base], queryFn: () => get<Offer>(base), retry: false, refetchOnWindowFocus: false })
watch(data, (d) => { if (d) document.title = `${d.service}, ${d.company}` }, { immediate: true })
const form = useForm()
const made = ref<{ number: string; when: string } | null>(null)
const take = () => form.submit(async () => { made.value = await post(base) })
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-lg px-4 py-8 sm:py-14">
    <div v-if="made" role="status" class="panel p-6"><UIcon name="i-lucide-circle-check" class="mb-3 size-8 text-success" /><h1 class="text-lg font-semibold">Your booking is confirmed</h1><p class="mt-2">{{ made.when }}</p><p class="mt-1 text-sm text-quiet">Booking number {{ made.number }}. We sent you an email with everything.</p></div>
    <div v-else-if="error" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This offer has ended</h1><p class="mt-2 text-sm text-quiet">The place went to the next person, or you booked it already.</p></div>
    <USkeleton v-else-if="!data" class="h-72 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header class="mb-6"><p class="text-sm text-quiet">{{ data.company }}</p><h1 class="text-2xl font-semibold tracking-tight break-words">A place is free for you</h1></header>
      <section class="panel space-y-1 p-5 sm:p-6">
        <p class="font-semibold break-words">{{ data.service }}</p><p>{{ data.when }}</p><p v-if="data.people > 1">{{ data.people }} people</p><p v-if="data.price" class="text-sm text-quiet">Price: {{ data.price }}<template v-if="data.deposit">, deposit {{ data.deposit }}</template></p>
        <p v-if="form.problem.value" role="alert" class="pt-2 text-sm text-bad">{{ form.problem.value }}</p>
        <UButton class="mt-4" size="lg" :loading="form.busy.value" @click="take">Book it</UButton>
      </section>
    </template>
  </main>
</template>
