<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import { useForm } from '../../core/ui/form'

const route = useRoute()
const path = `/api/open/restaurant/${route.params.company as string}/feedback/${route.params.key as string}`
const { data, error } = useQuery({ queryKey: ['open-feedback', path], queryFn: () => get<{ company: string; date: string; answered: boolean }>(path), retry: false })
const v = reactive({ food: 0, service: 0, place: 0, comment: '' })
const form = useForm()
const done = ref(false)
const asks = [['food', 'The food'], ['service', 'The service'], ['place', 'The place']] as const
async function send() { if (await form.submit(() => post(path, { food: v.food || null, service: v.service || null, place: v.place || null, comment: v.comment }))) done.value = true }
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-lg px-4 py-8 sm:py-12">
    <div v-if="error" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This page is not open any more</h1></div>
    <USkeleton v-else-if="!data" class="h-80 w-full rounded-xl" aria-label="Loading" />
    <div v-else-if="done || data.answered" class="panel p-6" role="status"><h1 class="text-lg font-semibold">Thank you!</h1><p class="mt-2 text-sm">{{ data.company }} got your answer.</p></div>
    <form v-else class="panel space-y-5 p-6" novalidate @submit.prevent="send">
      <div><p class="text-sm text-quiet">{{ data.company }}</p><h1 class="text-xl font-semibold">How was it on {{ formatDate(data.date) }}?</h1></div>
      <fieldset v-for="[key, title] in asks" :key="key">
        <legend class="mb-1 text-sm font-medium">{{ title }}</legend>
        <div class="flex gap-1"><label v-for="n in 5" :key="n" class="cursor-pointer rounded p-1 has-focus-visible:ring-2 has-focus-visible:ring-brand"><input v-model.number="v[key]" type="radio" :name="key" :value="n" class="sr-only" :aria-label="`${n} of 5`"><UIcon name="i-lucide-star" class="size-8" :class="n <= v[key] ? 'text-warning' : 'text-quiet/40'" /></label></div>
        <p v-if="form.fields.value[key]" class="mt-1 text-sm text-bad">{{ form.fields.value[key] }}</p>
      </fieldset>
      <FormField v-slot="x" label="Tell us more"><textarea :id="x.id" v-model="v.comment" class="input min-h-28" maxlength="2000" /></FormField>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Send</UButton>
    </form>
  </main>
</template>
