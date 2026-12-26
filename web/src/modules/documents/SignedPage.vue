<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref } from 'vue'
import { useRoute } from 'vue-router'
import { get } from '../../core/api'

/** The address on the last page of a signed copy: shows who signed, and whether a copy is the one that was made. */
interface Proof { company: string; name: string; fileName: string; finishedOn: string; fingerprint: string; sealed: string; people: { name: string; at: string }[] }
const address = useRoute().params.check as string
const { data, error } = useQuery({ queryKey: ['signed', address], queryFn: () => get<Proof>(`/api/open/signed/${encodeURIComponent(address)}`), retry: false })
const answer = ref<'' | 'SAME' | 'ORIGINAL' | 'OTHER'>('')
/** The file stays on this device: only its fingerprint is worked out here. */
async function check(e: Event) {
  const file = (e.target as HTMLInputElement).files?.[0]
  if (!file || !data.value) return
  const print = [...new Uint8Array(await crypto.subtle.digest('SHA-256', await file.arrayBuffer()))].map((b) => b.toString(16).padStart(2, '0')).join('')
  answer.value = print === data.value.sealed ? 'SAME' : print === data.value.fingerprint ? 'ORIGINAL' : 'OTHER'
}
const when = (moment: string) => new Intl.DateTimeFormat('en-GB', { dateStyle: 'medium', timeStyle: 'short' }).format(new Date(moment))
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-2xl space-y-6 px-4 py-8 sm:py-12">
    <div v-if="error" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">Nothing was found</h1><p class="mt-2 text-sm text-quiet">Check that the address is complete.</p></div>
    <USkeleton v-else-if="!data" class="h-64 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header><p class="text-sm text-quiet">{{ data.company }}</p><h1 class="text-2xl font-semibold tracking-tight break-words">{{ data.name }}</h1><p class="mt-1 break-words text-quiet">{{ data.fileName }}</p></header>
      <section class="panel p-5 text-sm" aria-label="Who signed">
        <h2 class="font-semibold">Signed by everybody</h2>
        <ul class="mt-2 divide-y divide-line"><li v-for="(p, i) in data.people" :key="i" class="flex flex-wrap justify-between gap-x-3 py-2"><span class="break-words">{{ p.name }}</span><span class="text-quiet">{{ when(p.at) }}</span></li></ul>
      </section>
      <section class="panel space-y-3 p-5 text-sm" aria-label="Check a copy">
        <h2 class="font-semibold">Is your copy the right one?</h2>
        <p class="text-quiet">Choose the file. It stays on your device and is not sent anywhere.</p>
        <input type="file" class="input" aria-label="Your copy" @change="check" />
        <p v-if="answer === 'SAME'" role="status" class="flex gap-2"><UIcon name="i-lucide-circle-check" class="size-5 shrink-0 text-success" />This is the signed copy. Nothing was changed.</p>
        <p v-else-if="answer === 'ORIGINAL'" role="status" class="flex gap-2"><UIcon name="i-lucide-info" class="size-5 shrink-0" />This is the file they signed, without the signatures and the history.</p>
        <p v-else-if="answer" role="status" class="flex gap-2 text-bad"><UIcon name="i-lucide-triangle-alert" class="size-5 shrink-0" />This is another file, or it was changed. Do not rely on it.</p>
      </section>
    </template>
  </main>
</template>
