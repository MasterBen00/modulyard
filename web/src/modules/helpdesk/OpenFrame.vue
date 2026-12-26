<script setup lang="ts">
/** The frame around everything a customer sees. */
defineProps<{ company?: string; title?: string; error?: Error | null; ready: boolean; home?: string | null }>()
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-3xl px-4 py-6 sm:py-10">
    <div v-if="error" role="alert" class="panel mx-auto max-w-md p-6"><h1 class="text-lg font-semibold">This page is not available</h1><p class="mt-2 text-sm text-quiet">{{ error.message }} Ask the company for a new address.</p></div>
    <USkeleton v-else-if="!ready" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header class="mb-6">
        <p class="text-sm text-quiet"><RouterLink v-if="home" :to="home" class="inline-flex items-center gap-1 hover:text-ink"><UIcon name="i-lucide-arrow-left" class="size-4" />{{ company }} help</RouterLink><template v-else>{{ company }}</template></p>
        <h1 class="text-2xl font-semibold tracking-tight break-words">{{ title }}</h1>
        <slot name="below" />
      </header>
      <slot />
    </template>
  </main>
</template>
