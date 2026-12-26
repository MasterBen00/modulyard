<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { get } from '../../core/api'
import { qrPath } from '../../core/ui/qr'
import { apart } from './shared'

const props = defineProps<{ base: string }>()
const { data } = useQuery({ queryKey: ['open', props.base, 'cards'], queryFn: async () => (await get<{ name: string; code: string; works: boolean }[]>(`${props.base}/cards`)).map((c) => ({ ...c, ...qrPath(c.code) })), retry: false })
</script>

<template>
  <section v-if="data?.length" class="panel p-5 sm:p-6" aria-label="Cards">
    <h2 class="font-semibold">{{ data.length === 1 ? 'Your card' : 'Cards' }}</h2>
    <p class="mt-1 text-sm text-quiet">Show this at the door.</p>
    <ul class="mt-4 grid grid-cols-2 gap-4"><li v-for="c in data" :key="c.code" class="text-center text-sm" :class="!c.works && 'opacity-40'"><svg :viewBox="`0 0 ${c.size} ${c.size}`" class="mx-auto w-full max-w-44 rounded bg-white" role="img" :aria-label="`QR code of ${c.name}`"><path :d="c.path" /></svg><p class="mt-2 font-medium break-words">{{ c.name }}</p><p class="font-mono text-xs break-all text-quiet">{{ apart(c.code) }}</p><p v-if="!c.works">Does not work at the moment</p></li></ul>
  </section>
</template>
