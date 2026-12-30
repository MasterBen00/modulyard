<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { get } from '../../core/api'
import { formatMoney } from '../../core/format'
import UploadFile from './UploadFile.vue'
import { day, STATES, type Amount, type DateEntry, type FileEntry } from './office'

interface Client { company: string; number: string; state: string; currency: string; dates: DateEntry[]; documents: FileEntry[]; bills: { number: string; dueOn: string; amount: Amount }[] }
const route = useRoute()
const path = computed(() => `/api/open/law/${route.params.company as string}/client/${route.params.key as string}`)
const { data, error } = useQuery({ queryKey: computed(() => ['law-client', path.value]), queryFn: () => get<Client>(path.value), retry: false, gcTime: 0 })
</script>
<template>
  <main class="mx-auto min-h-dvh w-full max-w-3xl space-y-5 px-4 py-8 text-sm sm:py-12">
    <div v-if="error" class="panel p-5" role="alert"><h1 class="text-xl font-semibold">This client page is unavailable</h1><p class="mt-2 text-quiet">Ask the office for a new link.</p></div>
    <p v-else-if="!data" class="text-quiet" role="status">Loading your matter</p>
    <template v-else>
      <header><p class="text-quiet wrap-anywhere">{{ data.company }}</p><h1 class="text-3xl font-semibold tracking-tight">Your matter</h1><p class="mt-2">{{ data.number }} · {{ STATES[data.state] }}</p></header>
      <section class="panel space-y-2 p-4 sm:p-5"><h2 class="font-semibold">Next dates</h2><p v-if="!data.dates.length" class="text-quiet">There are no dates to show.</p>
        <ul v-else class="divide-y divide-line"><li v-for="(d, i) in data.dates" :key="i" class="py-2"><b class="wrap-anywhere">{{ d.name }}</b><p class="text-quiet wrap-anywhere">{{ [day(d.dueOn), d.atTime?.slice(0, 5), d.court, d.place].filter(Boolean).join(' · ') }}</p></li></ul>
      </section>
      <section class="panel space-y-2 p-4 sm:p-5"><h2 class="font-semibold">Shared documents</h2><p v-if="!data.documents.length" class="text-quiet">There are no shared documents yet.</p>
        <ul v-else class="divide-y divide-line"><li v-for="f in data.documents" :key="f.id" class="py-2"><a class="link wrap-anywhere" :href="`${path}/files/${f.id}`">{{ f.name }}</a></li></ul>
      </section>
      <section class="panel space-y-2 p-4 sm:p-5"><h2 class="font-semibold">Open bills</h2><p v-if="!data.bills.length" class="text-quiet">There are no open bills.</p>
        <ul v-else class="divide-y divide-line"><li v-for="bill in data.bills" :key="bill.number" class="flex flex-wrap justify-between gap-2 py-2"><div><b>{{ bill.number }}</b><p class="text-quiet">Due {{ day(bill.dueOn) }}</p></div><b>{{ formatMoney(bill.amount, data.currency) }}</b></li></ul>
      </section>
      <section v-if="data.state !== 'CLOSED'" class="panel min-w-0 space-y-3 p-4 sm:p-5"><h2 class="font-semibold">Send a file</h2><UploadFile :path="path + '/files'" label="Send file" /></section>
    </template>
  </main>
</template>
