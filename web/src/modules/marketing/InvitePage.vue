<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'

interface Page { company: string; brand: string; from: string; gets: string }
const base = `/api/open/marketing/invite/${encodeURIComponent(useRoute().params.code as string)}`
const { data, error } = useQuery({ queryKey: ['open', base], queryFn: () => get<Page>(base), retry: false, refetchOnWindowFocus: false })
watch(data, (d) => { if (d) document.title = `An invitation to ${d.company}` }, { immediate: true })
const values = ref({ name: '', email: '' })
const website = ref('')
const sent = ref(false)
const { busy, problem, fields, submit } = useForm()
const send = () => submit(async () => { await post(base, { ...values.value, website: website.value }); sent.value = true })
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-lg px-4 py-8 sm:py-14">
    <div v-if="error" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This page is not available</h1><p class="mt-2 text-sm text-quiet">{{ error.message }}</p></div>
    <USkeleton v-else-if="!data" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header class="mb-6 border-l-4 pl-4" :style="{ borderColor: data.brand }"><p class="text-sm text-quiet">{{ data.company }}</p><h1 class="text-2xl font-semibold tracking-tight break-words">{{ data.from }} invites you</h1></header>
      <div v-if="sent" role="status" class="panel p-5 text-sm sm:p-6"><h2 class="mb-1 text-lg font-semibold">Thank you</h2><p>Use this email address when you buy from {{ data.company }}, so your invitation counts.</p></div>
      <form v-else class="panel relative space-y-4 p-5 sm:p-6" novalidate @submit.prevent="send">
        <p class="break-words">As a new customer you get: <strong>{{ data.gets }}</strong></p>
        <TextField v-model="values.name" label="Your name" required autocomplete="name" maxlength="200" :error="fields.name" />
        <TextField v-model="values.email" label="Email" type="email" required autocomplete="email" maxlength="254" :error="fields.email" help="Only to recognise you when you buy. This does not sign you up for newsletters." />
        <div class="absolute -left-[9999px] h-px w-px overflow-hidden" aria-hidden="true"><input v-model="website" name="website" tabindex="-1" autocomplete="off" /></div>
        <p v-if="problem && !Object.keys(fields).length" role="alert" class="text-sm text-bad">{{ problem }}</p>
        <UButton type="submit" :loading="busy">Accept the invitation</UButton>
      </form>
    </template>
  </main>
</template>
