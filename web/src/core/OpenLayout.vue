<script setup lang="ts">
import app from '../app.json'
// The logo's idea at full size: a business put together from parts, one of them being chosen now.
const parts = [
  'i-lucide-receipt-text', 'i-lucide-boxes', 'i-lucide-users', 'i-lucide-truck', 'i-lucide-calculator', '', 'i-lucide-calendar-days', 'i-lucide-shopping-cart', 'i-lucide-factory', 'i-lucide-wallet', 'i-lucide-store', 'i-lucide-id-card',
  '', 'i-lucide-folder-kanban', 'i-lucide-chart-column', 'i-lucide-key-round', 'i-lucide-wrench', 'i-lucide-headset', 'i-lucide-landmark', 'i-lucide-package-check', '', 'i-lucide-clipboard-list', 'i-lucide-building-2', 'i-lucide-messages-square',
]
const chosen = 9
</script>

<template>
  <div class="grid min-h-dvh lg:grid-cols-[minmax(0,1fr)_minmax(0,1.1fr)]">
    <main class="mx-auto flex w-full max-w-md flex-col justify-center px-5 py-10">
      <div class="mb-8 flex items-center gap-2.5"><img src="/logo.svg" alt="" class="size-7" /><span class="text-lg font-semibold tracking-tight">{{ app.name }}</span></div>
      <RouterView />
    </main>
    <div class="relative hidden overflow-hidden bg-yard-900 lg:block" aria-hidden="true">
      <div class="absolute top-1/2 left-1/2 grid w-[46rem] -translate-x-1/2 -translate-y-1/2 -rotate-12 grid-cols-4 gap-4">
        <div v-for="(icon, i) in parts" :key="i" class="grid aspect-square place-items-center rounded-3xl" :class="!icon ? 'border-2 border-dashed border-yard-700' : i === chosen ? '-translate-y-3 bg-[#ffb020] text-yard-950 shadow-2xl shadow-yard-950' : i % 5 === 1 ? 'bg-yard-600 text-yard-100' : 'bg-yard-800 text-yard-300'">
          <UIcon v-if="icon" :name="icon" class="size-14 rotate-12" />
        </div>
      </div>
    </div>
  </div>
</template>
