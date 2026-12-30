<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, nextTick, ref } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import LawForm from './LawForm.vue'
import LetterPrint from './LetterPrint.vue'
import { words } from './office'

interface Letter { company: string; number: string; name: string; text: string; acceptedAt: string | null; acceptedBy: string | null; signature: string | null }
const route = useRoute()
const path = computed(() => `/api/open/law/${route.params.company as string}/engagement/${route.params.key as string}`)
const { data, error, refetch } = useQuery({ queryKey: computed(() => ['law-engagement', path.value]), queryFn: () => get<Letter>(path.value), retry: false, gcTime: 0 })
const printing = ref(false)
async function print() { printing.value = true; await nextTick(); window.print(); printing.value = false }
</script>
<template>
  <main class="mx-auto min-h-dvh w-full max-w-3xl space-y-5 px-4 py-8 text-sm sm:py-12">
    <div v-if="error && !data" class="panel p-5" role="alert"><h1 class="text-xl font-semibold">This letter is unavailable</h1><p class="mt-2 text-quiet">Ask the office for a new link.</p></div>
    <p v-else-if="!data" class="text-quiet" role="status">Loading letter</p>
    <template v-else>
      <header class="flex flex-wrap justify-between gap-3"><div class="min-w-0"><p class="text-quiet wrap-anywhere">{{ data.company }} · {{ data.number }}</p><h1 class="mt-1 text-2xl font-semibold wrap-anywhere">{{ data.name }}</h1></div><UButton color="neutral" variant="outline" icon="i-lucide-printer" @click="print">Print letter</UButton></header>
      <article class="panel whitespace-pre-wrap wrap-anywhere p-4 text-base sm:p-6">{{ data.text }}</article>
      <p v-if="data.acceptedAt" class="panel p-4 text-success wrap-anywhere" role="status">Signed by {{ data.acceptedBy }} on {{ new Date(data.acceptedAt).toLocaleString('en-GB') }}.</p>
      <section v-else class="panel space-y-3 p-4 sm:p-6"><h2 class="font-semibold">Sign the letter</h2>
        <LawForm label="Sign letter" :fields="[{ key: 'name', label: 'Your full name', required: true }, { key: 'signature', label: 'Type your signature', required: true }, { key: 'agreed', label: 'I agree to this letter', type: 'checkbox' }]" :save="async (v) => { await post(path, { name: words(v.name), signature: words(v.signature), agreed: !!v.agreed }); await refetch() }" />
      </section>
      <LetterPrint v-if="printing" :company="data.company" :number="data.number" :name="data.name" :text="data.text" :signed="data.acceptedBy" :signature="data.signature" />
    </template>
  </main>
</template>
