<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { keepPrivate } from './learner'
import TextView from './TextView.vue'

/** Everybody with the address can register here for the courses that are open to all. */
interface Page { company: string; title: string; intro: string | null; courses: { id: string; name: string; about: string | null }[] }
const base = `/api/open/learning/page/${encodeURIComponent(useRoute().params.code as string)}`
keepPrivate()
const { data, error } = useQuery({ queryKey: ['open', base], queryFn: () => get<Page>(base), retry: false, refetchOnWindowFocus: false })
const values = ref({ course: null as string | null, name: '', email: '', website: '' })
watch(data, (d) => { if (d) { document.title = `${d.title}, ${d.company}`; if (d.courses.length === 1) values.value.course = d.courses[0]!.id } }, { immediate: true })
const form = useForm()
const done = ref(false)
const send = () => form.submit(async () => { await post(`${base}/register`, values.value); done.value = true; scrollTo({ top: 0 }) })
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-xl px-4 py-8 sm:py-14">
    <div v-if="error" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This page is not available</h1><p class="mt-2 text-sm text-quiet">{{ error.message }}</p></div>
    <USkeleton v-else-if="!data" class="h-[32rem] w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header class="mb-6"><p class="text-sm text-quiet">{{ data.company }}</p><h1 class="text-2xl font-semibold tracking-tight break-words">{{ data.title }}</h1><TextView v-if="data.intro" class="mt-3" :text="data.intro" /></header>
      <div v-if="done" role="status" class="panel p-6"><UIcon name="i-lucide-mail" class="mb-3 size-7 text-brand" /><h2 class="text-lg font-semibold">Look in your mailbox</h2><p class="mt-2 break-words">We sent a mail to {{ values.email }}. Open the link in it to confirm, and you can start.</p></div>
      <p v-else-if="!data.courses.length" class="panel p-6">No course is open right now. Please come back later.</p>
      <form v-else class="relative space-y-6" novalidate @submit.prevent="send">
        <fieldset><legend class="mb-2 text-sm font-medium">Course</legend>
          <div class="space-y-3"><label v-for="c in data.courses" :key="c.id" class="panel flex cursor-pointer items-start gap-3 p-4 has-checked:border-brand"><input v-model="values.course" type="radio" name="course" :value="c.id" class="mt-1" /><span class="min-w-0"><span class="block font-medium break-words">{{ c.name }}</span><TextView v-if="c.about" class="mt-1 text-sm text-quiet" :text="c.about" /></span></label></div>
          <p v-if="form.fields.value.course" role="alert" class="mt-1.5 text-sm text-bad">{{ form.fields.value.course }}</p>
        </fieldset>
        <div class="panel space-y-4 p-5">
          <TextField v-model="values.name" label="Your name" required autocomplete="name" maxlength="200" help="It stands on your certificate." :error="form.fields.value.name" />
          <TextField v-model="values.email" label="Email" type="email" required autocomplete="email" maxlength="254" :error="form.fields.value.email" />
          <!-- A trap for programs that fill in everything. People neither see it nor reach it. -->
          <div class="absolute -left-[9999px] h-px w-px overflow-hidden" aria-hidden="true"><input v-model="values.website" name="website" tabindex="-1" autocomplete="off" /></div>
          <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
          <UButton type="submit" :loading="form.busy.value">Register</UButton>
        </div>
      </form>
    </template>
  </main>
</template>
