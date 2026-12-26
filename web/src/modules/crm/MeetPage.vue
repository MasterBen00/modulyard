<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { dayName, dayOf, momentIn, timeOf } from './meeting'

/** Somebody outside the company picks a time. All times are shown in the time zone of the visitor. */
interface Offer { company: string; title: string; intro: string | null; kind: 'MEETING' | 'CALL'; minutes: number; place: string | null; timeZone: string; free: string[] }
const base = `/api/open/crm/meet/${encodeURIComponent(useRoute().params.code as string)}`
const { data, error, refetch } = useQuery({ queryKey: ['open', base], queryFn: () => get<Offer>(base), retry: false, refetchOnWindowFocus: false })
watch(data, (d) => { if (d) document.title = `${d.title}, ${d.company}` }, { immediate: true })
const zone = Intl.DateTimeFormat().resolvedOptions().timeZone
const days = computed(() => {
  const all = new Map<string, string[]>()
  for (const at of data.value?.free ?? []) all.set(dayOf(at, zone), [...(all.get(dayOf(at, zone)) ?? []), at])
  return all
})
const day = ref('')
watch(days, (all) => { if (!all.has(day.value)) day.value = [...all.keys()][0] ?? '' }, { immediate: true })
const at = ref('')
const form = useForm()
const values = ref({ name: '', organisation: '', email: '', phone: '', message: '', website: '' })
const made = ref<{ at: string; with: string } | null>(null)
async function send() {
  await form.submit(async () => { made.value = await post<{ at: string; with: string }>(base, { ...values.value, at: at.value }) })
  // Somebody else took it in the meantime.
  if (form.fields.value.at) {
    at.value = ''
    await refetch()
  }
}
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-2xl px-4 py-8 sm:py-14">
    <div v-if="error" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This page is not available</h1><p class="mt-2 text-sm text-quiet">{{ error.message }}</p></div>
    <USkeleton v-else-if="!data" class="h-[32rem] w-full rounded-xl" aria-label="Loading" />
    <div v-else-if="made" role="status" class="panel p-6">
      <UIcon name="i-lucide-circle-check" class="mb-3 size-7 text-success" />
      <h1 class="text-lg font-semibold">{{ momentIn(made.at, zone) }}</h1>
      <p class="mt-2 text-sm text-quiet">{{ data.title }} with {{ made.with }}. We sent you an email with a link to put it in your calendar or to call it off.</p>
    </div>
    <template v-else>
      <header class="mb-6">
        <p class="text-sm text-quiet">{{ data.company }}</p>
        <h1 class="text-2xl font-semibold tracking-tight break-words">{{ data.title }}</h1>
        <p class="mt-2 flex flex-wrap gap-x-4 gap-y-1 text-sm text-quiet"><span>{{ data.minutes }} minutes</span><span v-if="data.place" class="break-words">{{ data.place }}</span></p>
        <p v-if="data.intro" class="mt-2 text-sm whitespace-pre-wrap break-words text-quiet">{{ data.intro }}</p>
      </header>
      <p v-if="!data.free.length" class="panel p-6 text-sm">There is no free time at the moment. Please look again later.</p>
      <form v-else class="panel space-y-5 p-5 sm:p-6" novalidate @submit.prevent="send">
        <template v-if="!at">
          <p v-if="form.fields.value.at" role="alert" class="text-sm text-bad">{{ form.fields.value.at }}</p>
          <fieldset>
            <legend class="mb-2 text-sm font-medium">Day</legend>
            <div class="-m-1 flex max-h-60 flex-wrap gap-2 overflow-y-auto p-1">
              <UButton v-for="d in days.keys()" :key="d" :color="d === day ? 'primary' : 'neutral'" :variant="d === day ? 'solid' : 'outline'" :aria-pressed="d === day" @click="day = d">{{ dayName(d) }}</UButton>
            </div>
          </fieldset>
          <fieldset>
            <legend class="mb-2 text-sm font-medium">Time</legend>
            <div class="grid grid-cols-3 gap-2 sm:grid-cols-5"><UButton v-for="t in days.get(day)" :key="t" class="justify-center" color="neutral" variant="outline" @click="at = t">{{ timeOf(t, zone) }}</UButton></div>
            <p class="mt-3 text-xs text-quiet">Times are shown for {{ zone.replaceAll('_', ' ') }}.</p>
          </fieldset>
        </template>
        <template v-else>
          <div class="flex flex-wrap items-center justify-between gap-2"><h2 class="font-semibold">{{ momentIn(at, zone) }}</h2><UButton color="neutral" variant="ghost" icon="i-lucide-arrow-left" @click="at = ''">Another time</UButton></div>
          <TextField v-model="values.name" label="Your name" required autocomplete="name" maxlength="200" :error="form.fields.value.name" />
          <TextField v-model="values.email" label="Email" type="email" required autocomplete="email" maxlength="254" :error="form.fields.value.email" />
          <TextField v-model="values.phone" label="Phone" type="tel" autocomplete="tel" maxlength="40" :error="form.fields.value.phone" />
          <TextField v-model="values.organisation" label="Organisation" autocomplete="organization" maxlength="200" />
          <FormField v-slot="x" label="What is it about?" :error="form.fields.value.message"><textarea :id="x.id" v-model="values.message" class="input min-h-24" maxlength="5000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
          <div class="absolute -left-[9999px] h-px w-px overflow-hidden" aria-hidden="true"><input v-model="values.website" name="website" tabindex="-1" autocomplete="off" /></div>
          <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
          <UButton type="submit" :loading="form.busy.value">Agree on this time</UButton>
        </template>
      </form>
    </template>
  </main>
</template>
