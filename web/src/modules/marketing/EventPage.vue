<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'

interface Page { company: string; brand: string; name: string; about: string | null; when: string; place: string | null; online: boolean; left: number | null; over: boolean; cancelled: boolean }
const base = `/api/open/marketing/event/${encodeURIComponent(useRoute().params.code as string)}`
const { data, error } = useQuery({ queryKey: ['open', base], queryFn: () => get<Page>(base), retry: false, refetchOnWindowFocus: false })
watch(data, (d) => { if (d) document.title = `${d.name}, ${d.company}` }, { immediate: true })
const values = ref({ name: '', email: '', phone: '' })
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
      <header class="mb-6 border-l-4 pl-4" :style="{ borderColor: data.brand }"><p class="text-sm text-quiet">{{ data.company }}</p><h1 class="text-2xl font-semibold tracking-tight break-words">{{ data.name }}</h1></header>
      <section class="panel mb-5 space-y-3 p-5 text-sm sm:p-6" aria-label="About the event">
        <p class="flex gap-2.5"><UIcon name="i-lucide-clock" class="mt-0.5 size-4 shrink-0 text-quiet" />{{ data.when }}</p>
        <p v-if="data.place" class="flex gap-2.5 break-words"><UIcon name="i-lucide-map-pin" class="mt-0.5 size-4 shrink-0 text-quiet" />{{ data.place }}</p>
        <p v-if="data.online" class="flex gap-2.5"><UIcon name="i-lucide-video" class="mt-0.5 size-4 shrink-0 text-quiet" />You can join online. The address is on your ticket.</p>
        <p v-if="data.left !== null && !data.over" class="flex gap-2.5"><UIcon name="i-lucide-armchair" class="mt-0.5 size-4 shrink-0 text-quiet" />{{ data.left ? `${data.left} ${data.left === 1 ? 'seat' : 'seats'} left` : 'All seats are taken. You can join the waiting list.' }}</p>
        <p v-if="data.about" class="border-t border-line pt-3 whitespace-pre-wrap break-words">{{ data.about }}</p>
      </section>
      <p v-if="data.over" class="panel p-5 text-sm">{{ data.cancelled ? 'This event was cancelled.' : 'You cannot register any more, as this has started.' }}</p>
      <div v-else-if="sent" role="status" class="panel p-5 text-sm"><h2 class="mb-1 text-lg font-semibold">Look in your mail</h2><p>We sent you your ticket, or your place on the waiting list.</p></div>
      <form v-else class="panel relative space-y-4 p-5 sm:p-6" novalidate @submit.prevent="send">
        <TextField v-model="values.name" label="Your name" required autocomplete="name" maxlength="200" :error="fields.name" />
        <TextField v-model="values.email" label="Email" type="email" required autocomplete="email" maxlength="254" :error="fields.email" help="Your ticket goes there. We write to it only about this event." />
        <TextField v-model="values.phone" label="Phone" type="tel" autocomplete="tel" maxlength="40" :error="fields.phone" />
        <div class="absolute -left-[9999px] h-px w-px overflow-hidden" aria-hidden="true"><input v-model="website" name="website" tabindex="-1" autocomplete="off" /></div>
        <p v-if="problem && !Object.keys(fields).length" role="alert" class="text-sm text-bad">{{ problem }}</p>
        <UButton type="submit" :loading="busy">{{ data.left === 0 ? 'Join the waiting list' : 'Register' }}</UButton>
      </form>
    </template>
  </main>
</template>
