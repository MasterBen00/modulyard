<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate } from '../../core/format'
import { useForm } from '../../core/ui/form'
import { plural, STATES } from './kit'

interface Track { company: string; number: string; status: string; promisedOn: string; pieces: number; left: string; pay: boolean; storageText: string | null }
const route = useRoute()
const path = computed(() => `/api/open/laundry/${route.params.company}/order/${route.params.key}`)
const { data, error } = useQuery({ queryKey: computed(() => ['laundry-open-order', path.value]), queryFn: () => get<Track>(path.value), retry: false })
const form = useForm()
async function pay() {
  await form.submit(async () => { location.assign((await post<{ address: string }>(path.value + '/pay')).address) })
}
</script>

<template>
  <main class="mx-auto max-w-lg space-y-4 px-4 py-8">
    <div v-if="error" class="panel p-4 text-bad" role="alert"><h1>This order link cannot be opened.</h1></div>
    <template v-else-if="data">
      <header><p class="break-words text-sm text-quiet">{{ data.company }}</p><h1 class="break-words text-2xl font-semibold">Laundry order {{ data.number }}</h1></header>
      <section class="panel space-y-3 p-4">
        <p role="status" class="font-medium" :class="data.status === 'READY' ? 'text-success' : ''">{{ STATES[data.status] }}</p>
        <p>{{ plural(data.pieces, 'tag') }} · Promised {{ formatDate(data.promisedOn) }}</p>
        <p>Left to pay {{ data.left }}</p>
        <p v-if="data.storageText && ['READY', 'PART'].includes(data.status)" class="break-words text-sm text-quiet">{{ data.storageText }}</p>
        <p v-if="form.problem.value" class="text-bad" role="alert">{{ form.problem.value }}</p>
        <UButton v-if="data.pay" :loading="form.busy.value" @click="pay">Pay online</UButton>
      </section>
    </template>
    <p v-else class="text-quiet" role="status">Loading order</p>
  </main>
</template>
