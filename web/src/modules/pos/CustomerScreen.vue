<script setup lang="ts">
import { nextTick, ref, watch } from 'vue'
import { useTillScreen } from './display'

const shown = useTillScreen()
const list = ref<HTMLElement>()
// The newest line is what the customer looks for.
watch(shown, async () => { await nextTick(); list.value?.scrollTo({ top: list.value.scrollHeight }) })
document.title = 'Customer screen'
</script>

<template>
  <main class="flex h-dvh flex-col bg-page p-6 sm:p-10">
    <div v-if="!shown" class="m-auto text-center text-xl text-quiet">The till is closed</div>
    <div v-else-if="shown.done" class="m-auto text-center" role="status">
      <h1 class="text-4xl font-semibold sm:text-6xl">Thank you</h1>
      <p class="mt-4 text-xl text-quiet sm:text-2xl">Paid {{ shown.done.total }}</p>
      <p v-if="shown.done.change" class="mt-6 text-2xl font-semibold sm:text-4xl">Your change: {{ shown.done.change }}</p>
    </div>
    <div v-else-if="!shown.lines.length" class="m-auto text-center"><p class="text-xl text-quiet sm:text-2xl">Welcome to</p><h1 class="mt-2 text-4xl font-semibold break-words sm:text-6xl">{{ shown.company }}</h1></div>
    <template v-else>
      <h1 class="mb-4 text-lg font-medium text-quiet">{{ shown.company }}</h1>
      <ul ref="list" class="min-h-0 flex-1 divide-y divide-line overflow-y-auto text-xl sm:text-2xl" aria-label="Your things">
        <li v-for="(l, i) in shown.lines" :key="i" class="flex items-baseline gap-4 py-3"><span class="min-w-0 flex-1 break-words">{{ l.name }}</span><span class="shrink-0 text-base text-quiet sm:text-lg">{{ l.quantity }}</span><span class="shrink-0 tabular-nums">{{ l.amount }}</span></li>
      </ul>
      <p v-if="shown.tax" class="mt-4 flex justify-between text-lg text-quiet"><span>Tax</span><span class="tabular-nums">{{ shown.tax }}</span></p>
      <p class="mt-2 flex items-baseline justify-between border-t border-line pt-4 text-3xl font-semibold sm:text-5xl"><span>Total</span><span class="tabular-nums">{{ shown.total }}</span></p>
    </template>
  </main>
</template>
