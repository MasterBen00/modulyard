<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { useForm } from '../../core/ui/form'
import { keepPrivate } from './learner'

/** Needs a press, as programs that check mail open every link by themselves. */
const router = useRouter()
const base = `/api/open/learning/confirm/${encodeURIComponent(useRoute().params.token as string)}`
keepPrivate()
const { data, error } = useQuery({ queryKey: ['open', base], queryFn: () => get<{ company: string; course: string; name: string }>(base), retry: false, refetchOnWindowFocus: false })
watch(data, (d) => { if (d) document.title = `${d.course}, ${d.company}` }, { immediate: true })
const form = useForm()
const confirm = () => form.submit(async () => { const r = await post<{ token: string; enrolment: string }>(base); await router.replace(`/open/learning/${r.token}/${r.enrolment}`) })
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-lg px-4 py-8 sm:py-14">
    <div v-if="error" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This link does not work any more</h1><p class="mt-2 text-sm text-quiet">It may be older than 7 days. Register again to get a new one.</p></div>
    <USkeleton v-else-if="!data" class="h-48 w-full rounded-xl" aria-label="Loading" />
    <div v-else class="panel space-y-4 p-6"><p class="text-sm text-quiet">{{ data.company }}</p><h1 class="text-xl font-semibold tracking-tight break-words">{{ data.course }}</h1><p class="break-words">Hello {{ data.name }}. Confirm that you want to take this course.</p><p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p><UButton :loading="form.busy.value" @click="confirm">Confirm and start</UButton></div>
  </main>
</template>
