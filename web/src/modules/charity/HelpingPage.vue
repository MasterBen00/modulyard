<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { nextTick, ref } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import ShiftCard from './ShiftCard.vue'
import type { Shift } from './kit'

/** When help is needed, and becoming a volunteer. */
const company = useRoute().params.company as string
const path = `/api/open/charity/${company}`
const { data: p, error } = useQuery({ queryKey: ['open-shifts', path], retry: false, queryFn: async () => { const x = await get<{ company: string; zone: string; shifts: Shift[] }>(`${path}/shifts`); document.title = `Help with your time, ${x.company}`; return x } })
const v = ref({ name: '', email: '', phone: '', skills: '', days: '', agreed: false, website: '' })
const wish = ref<Shift | null>(null)
const sent = ref(false)
const form = useForm()
const box = ref<HTMLFormElement>()
async function choose(s: Shift) { wish.value = s; await nextTick(); box.value?.scrollIntoView({ behavior: 'smooth' }); box.value?.querySelector('input')?.focus({ preventScroll: true }) }
async function join() { if (await form.submit(() => post(`${path}/volunteers`, { ...v.value, shift: wish.value?.id ?? null }))) sent.value = true }
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-3xl space-y-6 px-4 py-8 text-sm sm:py-12">
    <div v-if="error && !p" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">We cannot find this page</h1><p class="mt-2 text-quiet">Please ask us how you can help.</p></div>
    <USkeleton v-else-if="!p" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header><p class="text-quiet">{{ p.company }}</p><h1 class="text-3xl font-semibold tracking-tight">Help with your time</h1><p class="mt-2 max-w-prose text-base">Tell us who you are. We get in touch, and then you choose yourself when you help.</p></header>
      <section v-if="p.shifts.length" aria-label="Help is needed here"><h2 class="mb-3 text-lg font-semibold">Help is needed here</h2><ul class="space-y-3"><ShiftCard v-for="s in p.shifts" :key="s.id" :shift="s" :zone="p.zone"><UButton v-if="s.free && !sent" color="neutral" variant="outline" @click="choose(s)">I can help</UButton></ShiftCard></ul></section>
      <p v-if="sent" role="status" class="rounded-md bg-success/10 p-4 text-base">Thank you! Look in your mail: there is a link to your own page.</p>
      <form v-else ref="box" class="panel space-y-4 p-5" novalidate aria-label="Become a volunteer" @submit.prevent="join"><h2 class="text-lg font-semibold">Become a volunteer</h2><p v-if="wish" class="rounded-md bg-brand/5 p-3">You would like to help with {{ wish.name }}. <button type="button" class="link" @click="wish = null">Take it away</button></p><div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-model="v.name" label="Your name" required maxlength="200" autocomplete="name" :error="form.fields.value.name" /><TextField v-model="v.email" type="email" label="Email" required maxlength="200" autocomplete="email" :error="form.fields.value.email" /><TextField v-model="v.phone" type="tel" label="Phone" maxlength="40" autocomplete="tel" :error="form.fields.value.phone" /><TextField v-model="v.days" label="When you have time" maxlength="300" /></div><TextField v-model="v.skills" label="What you are good at" maxlength="300" help="Such as cooking, driving, languages." /><input v-model="v.website" class="hidden" tabindex="-1" autocomplete="off" aria-hidden="true">
        <div><label class="flex items-start gap-2"><input v-model="v.agreed" type="checkbox" class="mt-0.5"><span>{{ p.company }} may keep these details to plan with me.</span></label><p v-if="form.fields.value.agreed" class="mt-1 text-bad">{{ form.fields.value.agreed }}</p></div><p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><UButton type="submit" size="lg" :loading="form.busy.value">I want to help</UButton></form>
    </template>
  </main>
</template>
