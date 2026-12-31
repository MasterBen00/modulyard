<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'

/** Customers choose their days, see what is free, and get a quote by email. Nobody signs in here. */
interface Thing { id: string; name: string; about: string | null; parts: string[]; papers: string[]; price: string | null; amount: string | null; deposit: string | null; free: number | null }
interface Page { company: string; note: string | null; terms: string | null; opens: string; today: string; things: Thing[]; branches: { id: string; name: string }[]; ways: string[]; oneWay: string | null }
const route = useRoute()
const path = `/api/open/rental/${route.params.company as string}`
const days = reactive({ startDate: '', startTime: '', endDate: '', endTime: '', branch: '', returnBranch: '' })
/** The last page that worked stays, so a wrong day shows its reason beside the days. */
const data = ref<Page>()
const ready = computed(() => !!days.startDate && !!days.endDate && (!data.value?.branches.length || !!days.branch))
const question = computed(() => (ready.value ? `?${new URLSearchParams(Object.entries(days).filter(([, v]) => v)).toString()}` : ''))
const { data: fresh, error, isFetching } = useQuery({ queryKey: computed(() => ['open-rental', path, question.value]), queryFn: () => get<Page>(path + question.value), retry: false })
watch(fresh, (d) => { if (!d) return; data.value = d; if (!days.startTime) { days.startTime = d.opens; days.endTime = d.opens } }, { immediate: true })

watch(() => days.branch, () => { days.returnBranch = '' })

const wanted = reactive<Record<string, number>>({})
const chosen = computed(() => (ready.value && !error.value ? (data.value?.things ?? []).filter((t) => (wanted[t.id] ?? 0) > 0 && (t.free ?? 0) >= wanted[t.id]!) : []))
const total = computed(() => chosen.value.reduce((sum, t) => sum + Number(t.amount ?? 0) * wanted[t.id]!, 0))
/** The currency and the way of writing numbers come from the prices the server wrote. */
const currency = computed(() => data.value?.things.find((t) => t.price)?.price?.split(' ')[0] ?? '')
const shown = computed(() => { try { return new Intl.NumberFormat(undefined, { style: 'currency', currencyDisplay: 'code', currency: currency.value }).format(total.value) } catch { return `${currency.value} ${total.value}` } })
function change(t: Thing, by: number) { wanted[t.id] = Math.min(Math.max((wanted[t.id] ?? 0) + by, 0), t.free ?? 0) }

const wish = reactive({ name: '', email: '', phone: '', note: '', website: '' })
const form = useForm()
const done = ref<{ number: string; email: string } | null>(null)
const general = computed(() => form.problem.value && !Object.keys(form.fields.value).length)
async function send() {
  await form.submit(async () => { done.value = await post<{ number: string; email: string }>(path, { ...Object.fromEntries(Object.entries(days).map(([k, v]) => [k, v || null])), ...wish, items: chosen.value.map((t) => ({ item: t.id, quantity: wanted[t.id] })) }) })
}
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-3xl space-y-6 px-4 py-8 sm:py-12">
    <div v-if="error && !data" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This page is not open</h1><p class="mt-2 text-sm text-quiet">Check the address, or ask the company.</p></div>
    <USkeleton v-else-if="!data" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header>
        <p class="text-sm text-quiet">{{ data.company }}</p>
        <h1 class="text-2xl font-semibold tracking-tight">Rent from us</h1>
        <p v-if="data.note" class="mt-2 break-words whitespace-pre-line">{{ data.note }}</p>
      </header>
      <section v-if="done" class="panel p-5 sm:p-6" role="status">
        <h2 class="text-lg font-semibold">Your quote is on its way</h2>
        <p class="mt-2">We sent {{ done.number ? `quote ${done.number}` : 'it' }} to {{ done.email }}. Open the link in that email and accept it. Only then are the things kept for you.</p>
      </section>
      <template v-else>
        <section class="panel p-5" aria-label="When">
          <div class="grid grid-cols-2 gap-4 sm:grid-cols-4">
            <TextField v-model="days.startDate" label="From" type="date" required :min="data.today" /><TextField v-model="days.startTime" label="Pick up at" type="time" />
            <TextField v-model="days.endDate" label="Until" type="date" required :min="days.startDate || data.today" /><TextField v-model="days.endTime" label="Bring back at" type="time" />
          </div>
          <div v-if="data.branches.length" class="mt-4 grid grid-cols-1 gap-4 sm:grid-cols-2">
            <FormField v-slot="x" label="Pick up in" required><select :id="x.id" v-model="days.branch" class="input"><option value="" disabled>Choose</option><option v-for="b in data.branches" :key="b.id" :value="b.id">{{ b.name }}</option></select></FormField>
            <FormField v-if="data.ways.length > 1" v-slot="x" label="Bring back to"><select :id="x.id" v-model="days.returnBranch" class="input"><option value="">The same place</option><option v-for="b in data.branches.filter((b) => b.id !== days.branch && data!.ways.includes(b.id))" :key="b.id" :value="b.id">{{ b.name }}</option></select></FormField>
          </div>
          <p v-if="data.oneWay" class="mt-3 text-sm">Bringing it back there costs {{ data.oneWay }} more for each one.</p>
          <p v-if="error" role="alert" class="mt-3 text-sm text-bad">{{ error.message }}</p>
          <p v-else-if="!ready" class="mt-3 text-sm text-quiet">Choose your days{{ data.branches.length ? ' and a place' : '' }} to see prices and what is free.</p>
        </section>

        <ul class="space-y-3" aria-label="Things to rent" :aria-busy="isFetching">
          <li v-for="t in data.things" :key="t.id" class="panel flex flex-wrap items-start gap-4 p-4" :class="{ 'opacity-60': ready && t.free === 0 }">
            <div class="min-w-0 flex-1 basis-60 text-sm">
              <h2 class="text-base font-semibold">{{ t.name }}</h2>
              <p v-if="t.about" class="mt-1 break-words whitespace-pre-line text-quiet">{{ t.about }}</p>
              <p v-if="t.parts.length" class="mt-1 text-quiet">With {{ t.parts.join(', ') }}</p>
              <p v-if="t.papers.length" class="mt-1 text-quiet">Please bring: {{ t.papers.join(', ') }}</p>
            </div>
            <div v-if="ready && !error && t.free !== null" class="ml-auto text-right text-sm">
              <p class="text-base font-semibold">{{ t.price }}</p>
              <p v-if="t.deposit" class="text-xs text-quiet">and {{ t.deposit }} deposit</p>
              <p class="text-xs" :class="t.free ? 'text-quiet' : 'text-bad'">{{ t.free ? `${t.free > 20 ? 'More than 20' : t.free} free` : 'Not free on these days' }}</p>
              <div v-if="t.free" class="mt-2 flex items-center justify-end gap-2" role="group" :aria-label="`How many of ${t.name}`">
                <UButton size="sm" color="neutral" variant="outline" icon="i-lucide-minus" :aria-label="`One ${t.name} less`" :disabled="!wanted[t.id]" @click="change(t, -1)" />
                <output class="w-6 text-center font-medium tabular-nums">{{ wanted[t.id] ?? 0 }}</output>
                <UButton size="sm" color="neutral" variant="outline" icon="i-lucide-plus" :aria-label="`One ${t.name} more`" :disabled="(wanted[t.id] ?? 0) >= t.free" @click="change(t, 1)" />
              </div>
            </div>
          </li>
        </ul>
        <p v-if="!data.things.length" class="text-sm text-quiet">Nothing can be rented online at the moment.</p>

        <form v-if="chosen.length" class="panel space-y-4 p-5 sm:p-6" novalidate @submit.prevent="send">
          <h2 class="flex flex-wrap items-baseline justify-between gap-2 text-lg font-semibold"><span>Get your quote</span><span>{{ shown }}</span></h2>
          <p v-if="data.oneWay" class="text-sm text-quiet">And {{ data.oneWay }} for each one, to bring it back to another place.</p>
          <ul class="text-sm text-quiet"><li v-for="t in chosen" :key="t.id">{{ wanted[t.id] }} x {{ t.name }}</li></ul>
          <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
            <TextField v-model="wish.name" label="Your name" required maxlength="200" autocomplete="name" :error="form.fields.value.name" />
            <TextField v-model="wish.email" label="Email" type="email" required maxlength="200" autocomplete="email" :error="form.fields.value.email" />
            <TextField v-model="wish.phone" label="Phone" type="tel" maxlength="40" autocomplete="tel" />
          </div>
          <FormField v-slot="x" label="Anything we should know?"><textarea :id="x.id" v-model="wish.note" class="input min-h-20" maxlength="1000" /></FormField>
          <div class="hidden" aria-hidden="true"><input v-model="wish.website" tabindex="-1" autocomplete="off" aria-label="Leave this empty" /></div>
          <details v-if="data.terms" class="text-sm"><summary class="cursor-pointer font-medium">Our terms</summary><p class="mt-2 max-h-60 overflow-y-auto break-words whitespace-pre-line text-quiet">{{ data.terms }}</p></details>
          <p v-if="general || form.fields.value.startDate || form.fields.value.endDate" role="alert" class="text-sm text-bad">{{ form.problem.value || form.fields.value.startDate || form.fields.value.endDate }}</p>
          <UButton type="submit" :loading="form.busy.value">Send me the quote</UButton>
          <p class="text-xs text-quiet">Nothing is booked yet. You accept the quote in the email.</p>
        </form>
      </template>
    </template>
  </main>
</template>
