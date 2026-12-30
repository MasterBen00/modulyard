<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { reactive, ref } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import BusyBars from './BusyBars.vue'

/** How busy the gym is, the classes of today, and a form for a trial visit. */
interface Page { company: string; note: string | null; full: number | null; busy: string[]; hour: number; classes: { id: string; name: string; time: string; minutes: number; booked: number; capacity: number; who: string | null }[] }
const route = useRoute()
const path = `/api/open/gym/${route.params.company as string}`
const { data: p, error } = useQuery({ queryKey: ['open-gym', path], queryFn: () => get<Page>(path), retry: false, refetchInterval: 60_000 })
const f = reactive({ name: '', email: '', phone: '', aim: '', wishes: '', cameFrom: '', agreed: false, website: '' })
const number = ref('')
const form = useForm()
const send = () => form.submit(async () => { number.value = (await post<{ number: string }>(`${path}/trial`, f)).number })
const words = (n: number) => (n < 30 ? 'Quiet now' : n < 65 ? 'Some people are here' : n < 90 ? 'Busy now' : 'Nearly full')
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-4xl space-y-6 px-4 py-8 text-sm sm:py-12">
    <div v-if="error && !p" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This page is closed</h1><p class="mt-2 text-quiet">Please call the gym.</p></div>
    <USkeleton v-else-if="!p" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header><h1 class="text-3xl font-semibold tracking-tight">{{ p.company }}</h1><p v-if="p.note" class="mt-2 max-w-2xl text-base whitespace-pre-line">{{ p.note }}</p></header>
      <div class="grid grid-cols-1 gap-6 md:grid-cols-2">
        <section class="panel p-5" aria-label="How busy it is"><template v-if="p.full !== null"><h2 class="text-base font-semibold">{{ words(p.full) }}</h2><div class="mt-3 h-3 overflow-hidden rounded-full bg-line" role="progressbar" aria-label="How full it is" :aria-valuenow="p.full" aria-valuemin="0" aria-valuemax="100"><div class="h-full rounded-full bg-brand" :style="{ width: `${p.full}%` }" /></div><p class="mt-1 text-quiet">About {{ p.full }}% full</p></template><h2 v-else class="text-base font-semibold">A day like today</h2><BusyBars class="mt-5" :hours="p.busy" :now="p.hour" /></section>
        <section class="panel p-5" aria-label="Classes today"><h2 class="text-base font-semibold">Classes today</h2><p v-if="!p.classes.length" class="mt-2 text-quiet">No classes today.</p><ul class="mt-2 divide-y divide-line"><li v-for="c in p.classes" :key="c.id" class="flex items-center gap-3 py-2"><span class="w-12 tabular-nums">{{ c.time }}</span><span class="min-w-0 flex-1"><span class="font-medium">{{ c.name }}</span><span class="block text-xs text-quiet">{{ [c.who, `${c.minutes} minutes`].filter(Boolean).join(', ') }}</span></span><span :class="c.booked >= c.capacity ? 'text-warning' : 'text-success'">{{ c.booked >= c.capacity ? 'Full' : `${c.capacity - c.booked} free` }}</span></li></ul></section>
      </div>
      <section v-if="number" class="panel p-6" role="status"><UIcon name="i-lucide-circle-check" class="size-8 text-success" /><h2 class="mt-2 text-lg font-semibold">Thank you, {{ f.name }}</h2><p class="mt-1">We got your request {{ number }} and write to you soon with a time that suits you.</p></section>
      <form v-else class="panel space-y-4 p-5 sm:p-6" novalidate aria-label="Trial visit" @submit.prevent="send"><h2 class="text-lg font-semibold">Come and try it</h2>
        <div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-model="f.name" label="Your name" required maxlength="200" autocomplete="name" :error="form.fields.value.name" /><TextField v-model="f.email" label="Your email" type="email" required maxlength="200" autocomplete="email" :error="form.fields.value.email" /><TextField v-model="f.phone" label="Your phone" type="tel" maxlength="40" autocomplete="tel" /><FormField v-slot="x" label="How did you find us?"><select :id="x.id" v-model="f.cameFrom" class="input"><option value="">Prefer not to say</option><option value="FRIEND">A friend</option><option value="WEB">Your website</option><option value="SOCIAL">Social media</option><option value="PAPER">Paper or poster</option><option value="OTHER">Something else</option></select></FormField></div>
        <TextField v-model="f.aim" label="What do you want to reach?" maxlength="200" placeholder="Such as: a stronger back" /><FormField v-slot="x" label="When can you come? Anything we should know?"><textarea :id="x.id" v-model="f.wishes" class="input min-h-20" maxlength="2000" /></FormField>
        <div class="hidden" aria-hidden="true"><label>Website<input v-model="f.website" tabindex="-1" autocomplete="off"></label></div>
        <label class="flex items-start gap-2"><input v-model="f.agreed" type="checkbox" class="mt-0.5"><span>The gym may keep these details to answer me</span></label><p v-if="form.fields.value.agreed" class="text-bad">{{ form.fields.value.agreed }}</p>
        <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p><UButton type="submit" size="lg" :loading="form.busy.value">Ask for a visit</UButton></form>
    </template>
  </main>
</template>
