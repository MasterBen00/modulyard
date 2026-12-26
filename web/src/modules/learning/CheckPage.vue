<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, Problem } from '../../core/api'
import { formatDate } from '../../core/format'
import TextField from '../../core/ui/TextField.vue'
import { keepPrivate } from './learner'
import { certificateState } from './types'

interface Check { name: string; course: string; issuedOn: string; expiresOn: string | null; state: keyof typeof certificateState }
const route = useRoute()
const router = useRouter()
keepPrivate()
document.title = 'Check a certificate'
const code = computed(() => (route.params.code as string) || '')
const typed = ref('')
watch(code, (c) => { typed.value = c }, { immediate: true })
const base = `/api/open/learning/check/${encodeURIComponent(route.params.company as string)}/`
const { data, error } = useQuery({ queryKey: computed(() => ['open', base, code.value]), queryFn: () => get<Check>(base + encodeURIComponent(code.value)), enabled: computed(() => !!code.value), retry: false, refetchOnWindowFocus: false })
const missing = computed(() => error.value instanceof Problem && error.value.status === 404)
const look = () => { if (typed.value.trim()) void router.replace(`/open/learning/check/${route.params.company as string}/${encodeURIComponent(typed.value.trim())}`) }
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-lg px-4 py-8 sm:py-14">
    <h1 class="mb-6 text-2xl font-semibold tracking-tight">Check a certificate</h1>
    <form class="panel mb-6 flex flex-wrap items-end gap-3 p-5" @submit.prevent="look"><div class="min-w-0 flex-1 basis-56"><TextField v-model="typed" label="Check code" autocomplete="off" spellcheck="false" maxlength="40" placeholder="XXXX-XXXX-XXXX-XXXX" /></div><UButton type="submit" color="neutral" variant="outline">Check</UButton></form>
    <template v-if="code">
      <div v-if="error" role="alert" class="panel p-6"><p class="flex items-start gap-2 font-medium"><UIcon name="i-lucide-circle-x" class="mt-0.5 size-5 shrink-0 text-bad" />{{ missing ? 'There is no certificate with this code' : error.message }}</p><p v-if="missing" class="mt-2 text-sm text-quiet">Check every letter and digit. The code stands at the bottom of the certificate.</p></div>
      <USkeleton v-else-if="!data" class="h-48 w-full rounded-xl" aria-label="Loading" />
      <section v-else class="panel space-y-5 p-6" aria-label="Certificate">
        <p class="flex items-center gap-2 font-medium" :class="data.state === 'VALID' ? 'text-success' : 'text-bad'"><UIcon :name="data.state === 'VALID' ? 'i-lucide-circle-check' : 'i-lucide-circle-x'" class="size-5 shrink-0" />{{ certificateState[data.state] }}</p>
        <dl class="space-y-3"><div><dt class="text-sm text-quiet">Name</dt><dd class="text-lg font-semibold break-words">{{ data.name }}</dd></div><div><dt class="text-sm text-quiet">Course</dt><dd class="break-words">{{ data.course }}</dd></div><div><dt class="text-sm text-quiet">Issued</dt><dd>{{ formatDate(data.issuedOn) }}</dd></div><div><dt class="text-sm text-quiet">Valid until</dt><dd>{{ data.expiresOn ? formatDate(data.expiresOn) : 'No end date' }}</dd></div></dl>
      </section>
    </template>
  </main>
</template>
