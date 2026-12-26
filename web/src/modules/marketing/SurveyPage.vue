<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import { useForm } from '../../core/ui/form'

interface Question { id: string; question: string; kind: 'SCORE' | 'STARS' | 'YES_NO' | 'CHOICE' | 'TEXT'; choices: string[]; needed: boolean }
const base = `/api/open/marketing/survey/${encodeURIComponent(useRoute().params.code as string)}`
const { data, error } = useQuery({ queryKey: ['open', base], queryFn: () => get<{ company: string; brand: string; title: string; about: string | null; questions: Question[] }>(base), retry: false, refetchOnWindowFocus: false })
watch(data, (d) => { if (d) document.title = `${d.title}, ${d.company}` }, { immediate: true })
const answers = ref<Record<string, string>>({})
const website = ref('')
const thanks = ref('')
const { busy, problem, fields, submit } = useForm()
const send = () => submit(async () => { thanks.value = (await post<{ text: string }>(base, { answers: answers.value, website: website.value })).text })
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-lg px-4 py-8 sm:py-14">
    <div v-if="error" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This page is not available</h1><p class="mt-2 text-sm text-quiet">{{ error.message }}</p></div>
    <USkeleton v-else-if="!data" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <div v-else-if="thanks" role="status" class="panel p-6"><UIcon name="i-lucide-circle-check" class="mb-3 size-7 text-success" /><p class="whitespace-pre-wrap break-words">{{ thanks }}</p></div>
    <template v-else>
      <header class="mb-6 border-l-4 pl-4" :style="{ borderColor: data.brand }"><p class="text-sm text-quiet">{{ data.company }}</p><h1 class="text-2xl font-semibold tracking-tight break-words">{{ data.title }}</h1></header>
      <p v-if="data.about" class="mb-6 whitespace-pre-wrap break-words">{{ data.about }}</p>
      <form class="panel relative space-y-6 p-5 sm:p-6" novalidate @submit.prevent="send">
        <template v-for="q in data.questions" :key="q.id">
          <FormField v-if="q.kind === 'TEXT'" v-slot="x" :label="q.question" :required="q.needed" :error="fields[q.id]"><textarea :id="x.id" v-model="answers[q.id]" class="input min-h-24" maxlength="5000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
          <fieldset v-else :aria-describedby="fields[q.id] ? `${q.id}-note` : undefined">
            <legend class="mb-2 text-sm font-medium break-words">{{ q.question }}<span v-if="q.needed" class="font-normal text-quiet"> (required)</span></legend>
            <div class="flex flex-wrap gap-1.5">
              <label v-for="c in q.choices" :key="c" class="flex min-h-10 cursor-pointer items-center justify-center rounded-md border px-3 text-sm focus-within:outline-2 focus-within:outline-offset-2 focus-within:outline-primary" :class="[answers[q.id] === c ? 'border-primary bg-primary text-inverted' : 'border-line hover:bg-raised', q.kind === 'SCORE' && 'min-w-9 px-1.5']">
                <input v-model="answers[q.id]" type="radio" :name="q.id" :value="c" class="sr-only" /><span>{{ c }}</span><UIcon v-if="q.kind === 'STARS'" name="i-lucide-star" class="ml-1 size-3.5" />
              </label>
            </div>
            <p v-if="q.kind === 'SCORE'" class="mt-1.5 text-xs text-quiet">0 means not at all, 10 means very much</p>
            <p v-if="fields[q.id]" :id="`${q.id}-note`" role="alert" class="mt-1.5 text-sm text-bad">{{ fields[q.id] }}</p>
          </fieldset>
        </template>
        <div class="absolute -left-[9999px] h-px w-px overflow-hidden" aria-hidden="true"><input v-model="website" name="website" tabindex="-1" autocomplete="off" /></div>
        <p v-if="problem && !Object.keys(fields).length" role="alert" class="text-sm text-bad">{{ problem }}</p>
        <div><UButton type="submit" :loading="busy">Send</UButton><p class="mt-3 text-sm text-quiet">We do not keep who answered.</p></div>
      </form>
    </template>
  </main>
</template>
