<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { time } from './kit'

/** The price list of the shop, a form to ask for a repair, and the way to a repair that runs. */
interface Price { id: string; kind: string; name: string; model: string | null; about: string | null; price: string | null; from: boolean; minutes: number | null }
interface Page { company: string; note: string | null; terms: string | null; track: boolean; kinds: { id: string; name: string; numberName: string | null; plate: boolean }[]; prices: Price[] }
const route = useRoute()
const path = `/api/open/repairs/${route.params.company as string}`
const { data: p, error } = useQuery({ queryKey: ['open-repairs', path], queryFn: () => get<Page>(path), retry: false, refetchOnWindowFocus: false })
const f = reactive({ kindId: '', brand: '', model: '', serial: '', faults: [] as string[], problem: '', name: '', email: '', phone: '', comesAt: '', agreed: false, website: '' })
watch(p, (d) => { if (d?.kinds.length && !f.kindId) f.kindId = d.kinds[0]!.id }, { immediate: true })
watch(() => f.kindId, () => { f.faults = [] })
const kind = computed(() => p.value?.kinds.find((k) => k.id === f.kindId))
const prices = computed(() => (p.value?.prices ?? []).filter((x) => x.kind === f.kindId))
const form = useForm()
const e = computed(() => form.fields.value)
const asked = ref<{ number: string; address: string | null } | null>(null)
const send = () => form.submit(async () => { asked.value = await post(`${path}/ask`, { ...f, comesAt: f.comesAt ? new Date(f.comesAt).toISOString() : null }); window.scrollTo(0, 0) })
const t = reactive({ number: '', contact: '' })
const tracking = useForm()
const track = () => tracking.submit(async () => { location.assign((await post<{ address: string }>(`${path}/find`, t)).address) })
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-4xl space-y-6 px-4 py-8 text-sm sm:py-12">
    <div v-if="error && !p" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This page is closed</h1><p class="mt-2 text-quiet">Please call the shop.</p></div>
    <USkeleton v-else-if="!p" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header><h1 class="text-3xl font-semibold tracking-tight">{{ p.company }}</h1><p v-if="p.note" class="mt-2 max-w-2xl text-base whitespace-pre-line">{{ p.note }}</p></header>
      <section v-if="asked" class="panel p-6" role="status"><UIcon name="i-lucide-circle-check" class="size-8 text-success" /><h2 class="mt-2 text-lg font-semibold">Thank you, {{ f.name }}</h2><p class="mt-1">Your repair has the number {{ asked.number }}. Please bring it to us, and tell us this number.</p><UButton v-if="asked.address" class="mt-4" :to="asked.address" external>Open the page of your repair</UButton></section>
      <form v-if="p.track" class="panel p-5" novalidate aria-label="Find your repair" @submit.prevent="track"><h2 class="text-base font-semibold">Is your thing with us already?</h2><div class="mt-3 grid grid-cols-1 items-start gap-4 sm:grid-cols-[1fr_1fr_auto]"><TextField v-model="t.number" label="Number of the repair" maxlength="40" placeholder="JOB-..." :error="tracking.fields.value.number" /><TextField v-model="t.contact" label="Your email or phone" maxlength="200" /><UButton type="submit" color="neutral" variant="outline" class="sm:mt-6" :loading="tracking.busy.value">See how far it is</UButton></div><p v-if="tracking.problem.value && !tracking.fields.value.number" role="alert" class="mt-2 text-bad">{{ tracking.problem.value }}</p></form>
      <form v-if="p.kinds.length && !asked" class="space-y-6" novalidate aria-label="Ask for a repair" @submit.prevent="send">
        <section class="panel space-y-4 p-5 sm:p-6"><h2 class="text-lg font-semibold">What can we repair for you?</h2>
          <div class="flex flex-wrap gap-2" role="radiogroup" aria-label="Kind"><label v-for="k in p.kinds" :key="k.id" class="cursor-pointer rounded-md border px-4 py-2.5" :class="f.kindId === k.id ? 'border-brand bg-brand/10 font-medium' : 'border-line'"><input v-model="f.kindId" type="radio" :value="k.id" class="sr-only">{{ k.name }}</label></div>
          <ul v-if="prices.length" class="grid grid-cols-1 gap-2 sm:grid-cols-2"><li v-for="x in prices" :key="x.id"><label class="flex h-full cursor-pointer items-start gap-3 rounded-lg border p-3" :class="f.faults.includes(x.id) ? 'border-brand bg-brand/10' : 'border-line'"><input v-model="f.faults" type="checkbox" :value="x.id" class="mt-0.5"><span class="min-w-0 flex-1"><span class="font-medium">{{ x.name }}{{ x.model ? `, ${x.model}` : '' }}</span><span v-if="x.about" class="block text-quiet">{{ x.about }}</span><span v-if="x.minutes" class="block text-xs text-quiet">About {{ time(x.minutes) }} of work</span></span><span class="text-right font-medium tabular-nums">{{ x.price ? `${x.from ? 'from ' : ''}${x.price}` : 'Ask us' }}</span></label></li></ul>
          <p v-if="e.faults || e.kindId" role="alert" class="text-bad">{{ e.faults ?? e.kindId }}</p>
        </section>
        <section class="panel space-y-4 p-5 sm:p-6"><h2 class="text-lg font-semibold">Tell us more</h2>
          <div class="grid grid-cols-1 gap-4 sm:grid-cols-3"><TextField v-model="f.brand" label="Brand" maxlength="100" /><TextField v-model="f.model" label="Model" maxlength="100" /><TextField v-model="f.serial" :label="kind?.numberName || 'Serial number'" maxlength="100" help="If you know it." /></div>
          <FormField v-slot="x" label="What is wrong?" :error="e.problem"><textarea :id="x.id" v-model="f.problem" class="input min-h-24" maxlength="4000" /></FormField>
          <div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-model="f.name" label="Your name" required maxlength="200" autocomplete="name" :error="e.name" /><TextField v-model="f.email" label="Your email" type="email" required maxlength="200" autocomplete="email" :error="e.email" /><TextField v-model="f.phone" label="Phone" type="tel" maxlength="50" autocomplete="tel" :error="e.phone" /><TextField v-model="f.comesAt" label="When do you bring it?" type="datetime-local" :error="e.comesAt" /></div>
          <div class="hidden" aria-hidden="true"><label>Website<input v-model="f.website" tabindex="-1" autocomplete="off"></label></div>
          <details v-if="p.terms"><summary class="cursor-pointer">Our terms</summary><p class="mt-2 whitespace-pre-line text-quiet">{{ p.terms }}</p></details>
          <label class="flex items-start gap-2"><input v-model="f.agreed" type="checkbox" class="mt-0.5"><span>{{ p.terms ? 'I agree to the terms, and the shop may keep these details for my repair' : 'The shop may keep these details for my repair' }}</span></label><p v-if="e.agreed" class="text-bad">{{ e.agreed }}</p>
          <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p><UButton type="submit" size="lg" :loading="form.busy.value">Ask for the repair</UButton>
        </section>
      </form>
    </template>
  </main>
</template>
