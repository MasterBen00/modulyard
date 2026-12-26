<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { attempt } from '../../core/ui/toast'
import { qrPath } from '../../core/ui/qr'

interface Ticket { company: string; brand: string; event: string; when: string; place: string | null; online: string | null; name: string; state: 'COMING' | 'WAITING' | 'CAME' | 'CANCELLED'; cancelled: boolean; mayCancel: boolean }
const base = `/api/open/marketing/ticket/${encodeURIComponent(useRoute().params.token as string)}`
const queries = useQueryClient()
const { data, error } = useQuery({ queryKey: ['open', base], queryFn: () => get<Ticket>(base), retry: false })
const code = qrPath(location.origin + location.pathname)
const says = computed(() => data.value?.cancelled ? 'This event was cancelled' : { COMING: 'You have a seat', WAITING: 'You are on the waiting list', CAME: 'You were there', CANCELLED: 'You cancelled' }[data.value!.state])
const sure = ref(false)
const cancel = () => attempt(async () => { queries.setQueryData(['open', base], await post<Ticket>(`${base}/cancel`)); sure.value = false })
document.title = 'Your ticket'
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-md px-4 py-8 sm:py-14">
    <div v-if="error" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This page is not available</h1><p class="mt-2 text-sm text-quiet">{{ error.message }}</p></div>
    <USkeleton v-else-if="!data" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <div v-else class="panel overflow-hidden">
      <div class="border-t-4 p-6 text-center" :style="{ borderColor: data.brand }">
        <p class="text-sm text-quiet">{{ data.company }}</p>
        <h1 class="mt-1 text-xl font-semibold break-words">{{ data.event }}</h1>
        <p class="mt-3 text-sm">{{ data.when }}</p>
        <p v-if="data.place" class="text-sm break-words">{{ data.place }}</p>
        <a v-if="data.online && !data.cancelled" :href="data.online" class="link mt-1 inline-block text-sm break-all" rel="noopener noreferrer">Join online</a>
        <svg v-if="data.state === 'COMING' && !data.cancelled" :viewBox="`0 0 ${code.size} ${code.size}`" class="mx-auto mt-5 w-full max-w-52 rounded bg-white" role="img" aria-label="QR code of your ticket"><path :d="code.path" fill="#000" /></svg>
        <p class="mt-5 font-medium break-words">{{ data.name }}</p>
        <p class="text-sm text-quiet" role="status">{{ says }}</p>
      </div>
      <div v-if="data.mayCancel" class="border-t border-line p-4 text-center text-sm">
        <UButton v-if="!sure" color="neutral" variant="outline" @click="sure = true">I cannot come</UButton>
        <div v-else class="flex flex-wrap items-center justify-center gap-2"><span>Give your seat to somebody else?</span><UButton color="error" @click="cancel">Yes, cancel</UButton><UButton color="neutral" variant="outline" @click="sure = false">No</UButton></div>
      </div>
    </div>
  </main>
</template>
