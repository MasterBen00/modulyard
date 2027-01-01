<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'

/** Guests choose a day and see only times when a table is free. Nobody signs in here. */
interface Page { company: string; note: string | null; today: string; last: string; most: number; areas: string[]; depositFrom: number | null; depositEach: string | null; menu: boolean; slots: { time: string; service: string }[] }
const route = useRoute()
const path = `/api/open/restaurant/${route.params.company as string}`
const v = reactive({ date: '', people: 2, time: '', area: '', occasion: '', name: '', email: '', phone: '', allergies: '', wishes: '', chairs: '', website: '' })
const data = ref<Page>()
const { data: fresh, error, isFetching, refetch } = useQuery({ queryKey: computed(() => ['open-table', path, v.date, v.people]), queryFn: () => get<Page>(v.date ? `${path}?date=${v.date}&people=${v.people}` : path), retry: false })
watch(fresh, (d) => {
  if (!d) return
  data.value = d
  if (!v.date) v.date = d.today
  if (v.time && !d.slots.some((s) => s.time === v.time)) v.time = ''
}, { immediate: true })
const services = computed(() => [...new Set(data.value?.slots.map((s) => s.service) ?? [])])
const deposit = computed(() => !!data.value?.depositFrom && !!data.value.depositEach && v.people >= data.value.depositFrom)
const form = useForm()
const done = ref<{ number: string; time: string; date: string; people: number; deposit: string | null } | null>(null)
async function send() {
  const ok = await form.submit(async () => { done.value = await post(path, { ...v, area: v.area || null, occasion: v.occasion || null, chairs: /^\d+$/.test(v.chairs) ? Number(v.chairs) : null }) })
  if (!ok) await refetch()
}
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-2xl space-y-6 px-4 py-8 sm:py-12">
    <div v-if="error && !data" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This page is not open</h1><p class="mt-2 text-sm text-quiet">Check the address, or call the restaurant.</p></div>
    <USkeleton v-else-if="!data" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header class="flex flex-wrap items-end justify-between gap-3">
        <div class="min-w-0"><p class="text-sm text-quiet">{{ data.company }}</p><h1 class="text-2xl font-semibold tracking-tight">Book a table</h1></div>
        <RouterLink v-if="data.menu" :to="`/table/${route.params.company}/menu`" class="link text-sm">See the menu</RouterLink>
        <p v-if="data.note" class="w-full break-words whitespace-pre-line">{{ data.note }}</p>
      </header>
      <section v-if="done" class="panel p-6" role="status">
        <h2 class="text-lg font-semibold">Your table is booked</h2>
        <p class="mt-2">{{ formatDate(done.date) }} at {{ done.time }} for {{ done.people }}{{ done.people === 1 ? ' person' : ' people' }}. We sent it to {{ v.email }}. With the link there you can confirm or cancel{{ done.deposit ? `, and pay the deposit of ${done.deposit}` : '' }}.</p>
        <p v-if="done.number" class="mt-2 text-sm text-quiet">Your number is {{ done.number }}.</p>
      </section>
      <form v-else class="space-y-6" novalidate @submit.prevent="send">
        <section class="panel space-y-5 p-5 sm:p-6" aria-label="When">
          <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
            <TextField v-model="v.date" label="Day" type="date" required :min="data.today" :max="data.last" />
            <FormField v-slot="x" label="People"><select :id="x.id" v-model.number="v.people" class="input"><option v-for="n in data.most" :key="n" :value="n">{{ n }}</option></select></FormField>
          </div>
          <p v-if="error" role="alert" class="text-sm text-bad">{{ error.message }}</p>
          <div v-else :aria-busy="isFetching" class="space-y-4">
            <fieldset v-for="s in services" :key="s"><legend class="mb-2 text-sm font-medium">{{ s }}</legend><div class="grid grid-cols-4 gap-2 sm:grid-cols-6"><label v-for="t in data.slots.filter((t) => t.service === s)" :key="t.time" class="cursor-pointer rounded-md border border-line py-2 text-center text-sm tabular-nums has-checked:border-brand has-checked:bg-brand has-checked:text-white dark:has-checked:text-black has-focus-visible:ring-2 has-focus-visible:ring-brand"><input v-model="v.time" type="radio" name="time" :value="t.time" class="sr-only">{{ t.time }}</label></div></fieldset>
            <p v-if="v.date && !data.slots.length && !isFetching" class="text-sm">No table is free online on this day. Choose another day, or call us.</p>
          </div>
        </section>
        <section v-if="v.time" class="panel space-y-4 p-5 sm:p-6" aria-label="About you">
          <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
            <TextField v-model="v.name" label="Your name" required maxlength="200" autocomplete="name" :error="form.fields.value.name" />
            <TextField v-model="v.email" label="Email" type="email" required maxlength="200" autocomplete="email" :error="form.fields.value.email" />
            <TextField v-model="v.phone" label="Phone" type="tel" maxlength="40" autocomplete="tel" />
            <FormField v-slot="x" label="Occasion"><select :id="x.id" v-model="v.occasion" class="input"><option value="">None</option><option value="BIRTHDAY">Birthday</option><option value="ANNIVERSARY">Anniversary</option><option value="BUSINESS">Business meal</option><option value="DATE">A date</option><option value="FAMILY">Family</option><option value="OTHER">Something else</option></select></FormField>
            <FormField v-if="data.areas.length > 1" v-slot="x" label="Where you like to sit" help="We try, but cannot promise it."><select :id="x.id" v-model="v.area" class="input"><option value="">Anywhere</option><option v-for="a in data.areas" :key="a">{{ a }}</option></select></FormField>
            <TextField v-model="v.chairs" label="High chairs" inputmode="numeric" maxlength="2" />
          </div>
          <TextField v-model="v.allergies" label="Allergies" maxlength="500" help="The kitchen sees this." />
          <FormField v-slot="x" label="Anything else?"><textarea :id="x.id" v-model="v.wishes" class="input min-h-20" maxlength="1000" /></FormField>
          <div class="hidden" aria-hidden="true"><input v-model="v.website" tabindex="-1" autocomplete="off" aria-label="Leave this empty" /></div>
          <p v-if="deposit" class="rounded-md border border-line p-3 text-sm">For this many people we ask a deposit of {{ data.depositEach }} each. It is taken off your bill.</p>
          <p v-if="form.problem.value && !Object.keys(form.fields.value).length || form.fields.value.time || form.fields.value.date" role="alert" class="text-sm text-bad">{{ form.fields.value.time || form.fields.value.date || form.problem.value }}</p>
          <UButton type="submit" size="lg" :loading="form.busy.value">Book for {{ v.time }}</UButton>
        </section>
      </form>
    </template>
  </main>
</template>
