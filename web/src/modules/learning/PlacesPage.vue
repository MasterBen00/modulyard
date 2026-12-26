<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { keepPrivate } from './learner'

/** Somebody who bought places in a course says who takes them. */
interface Places { company: string; offer: string; courses: string[]; days: number | null; places: number; taken: { name: string }[] }
const base = `/api/open/learning/places/${encodeURIComponent(useRoute().params.token as string)}`
keepPrivate()
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['open', base], queryFn: () => get<Places>(base), retry: false, refetchOnWindowFocus: false })
watch(data, (d) => { if (d) document.title = `${d.offer}, ${d.company}` }, { immediate: true })
const left = computed(() => (data.value ? Math.max(0, data.value.places - data.value.taken.length) : 0))
const values = ref({ name: '', email: '' })
const form = useForm()
const last = ref('')
const give = () => form.submit(async () => {
  client.setQueryData(['open', base], await post<Places>(base, values.value))
  last.value = values.value.name
  values.value = { name: '', email: '' }
})
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-xl px-4 py-8 sm:py-14">
    <div v-if="error" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This page is not available</h1><p class="mt-2 text-sm text-quiet">{{ error.message }}</p></div>
    <USkeleton v-else-if="!data" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header class="mb-6"><p class="text-sm text-quiet">{{ data.company }}</p><h1 class="text-2xl font-semibold tracking-tight break-words">{{ data.offer }}</h1><p class="mt-2">{{ data.courses.join(', ') }}<template v-if="data.days">. Open for {{ data.days }} days from the day you paid.</template></p></header>
      <p v-if="last" role="status" class="panel mb-4 p-4 text-sm"><UIcon name="i-lucide-mail-check" class="mr-2 inline-block size-4 align-text-bottom text-success" />{{ last }} gets an email with a link to start.</p>
      <form v-if="left" :key="data.taken.length" class="panel space-y-4 p-5" novalidate @submit.prevent="give">
        <h2 class="font-semibold">Who takes a place? <span class="font-normal text-quiet">{{ left }} left</span></h2>
        <TextField v-model="values.name" label="Name" required maxlength="200" help="It stands on the certificate." :error="form.fields.value.name" />
        <TextField v-model="values.email" label="Email" type="email" required maxlength="254" help="Check it well. The place cannot be given to somebody else later." :error="form.fields.value.email" />
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Give this place</UButton>
      </form>
      <p v-else class="panel p-5 text-sm">All places are taken.</p>
      <section v-if="data.taken.length" class="panel mt-4 p-5 text-sm" aria-label="Places given"><h2 class="font-semibold">Places given</h2><ul class="mt-2 divide-y divide-line"><li v-for="(t, i) in data.taken" :key="i" class="py-2 break-words">{{ t.name }}</li></ul></section>
    </template>
  </main>
</template>
