<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'

/** What the company does at customers, and a form to ask for a visit. */
interface Page { company: string; note: string | null; terms: string | null; kinds: { id: string; name: string; about: string | null; price: string | null; hour: string | null }[] }
const route = useRoute()
const path = `/api/open/fieldservice/${route.params.company as string}`
const { data: p, error } = useQuery({ queryKey: ['open-service', path], queryFn: () => get<Page>(path), retry: false, refetchOnWindowFocus: false })
const f = reactive({ kindId: '', problem: '', address: '', access: '', wishOn: '', wishPart: 'ANY', name: '', email: '', phone: '', agreed: false, website: '' })
watch(p, (d) => { if (d?.kinds.length === 1) f.kindId = d.kinds[0]!.id }, { immediate: true })
const form = useForm()
const e = computed(() => form.fields.value)
const asked = ref<{ number: string; address: string | null } | null>(null)
const send = () => form.submit(async () => { asked.value = await post(`${path}/ask`, { ...f, kindId: f.kindId || null, wishOn: f.wishOn || null }); window.scrollTo(0, 0) })
const price = (k: Page['kinds'][number]) => [k.price, k.hour && `${k.hour} an hour`].filter(Boolean).join(' and ') || 'Ask us'
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-3xl space-y-6 px-4 py-8 text-sm sm:py-12">
    <div v-if="error && !p" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This page is closed</h1><p class="mt-2 text-quiet">Please call us.</p></div>
    <USkeleton v-else-if="!p" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header><h1 class="text-3xl font-semibold tracking-tight">{{ p.company }}</h1><p v-if="p.note" class="mt-2 max-w-2xl text-base whitespace-pre-line">{{ p.note }}</p></header>
      <section v-if="asked" class="panel p-6" role="status"><UIcon name="i-lucide-circle-check" class="size-8 text-success" /><h2 class="mt-2 text-lg font-semibold">Thank you, {{ f.name }}</h2><p class="mt-1">Your visit has the number {{ asked.number }}. We write to you as soon as we know when we can come.</p><UButton v-if="asked.address" class="mt-4" :to="asked.address" external>Open the page of your visit</UButton></section>
      <p v-else-if="!p.kinds.length" class="panel p-6">Nothing can be asked for online at the moment.</p>
      <form v-else class="space-y-6" novalidate aria-label="Ask for a visit" @submit.prevent="send">
        <section class="panel space-y-4 p-5 sm:p-6"><h2 class="text-lg font-semibold">What can we do for you?</h2>
          <div class="grid grid-cols-1 gap-2 sm:grid-cols-2" role="radiogroup" aria-label="Kind of visit"><label v-for="k in p.kinds" :key="k.id" class="flex cursor-pointer items-start gap-3 rounded-lg border p-3" :class="f.kindId === k.id ? 'border-brand bg-brand/10' : 'border-line'"><input v-model="f.kindId" type="radio" :value="k.id" class="mt-0.5"><span class="min-w-0 flex-1"><span class="font-medium">{{ k.name }}</span><span v-if="k.about" class="block text-quiet">{{ k.about }}</span><span class="mt-1 block tabular-nums">{{ price(k) }}</span></span></label></div><p v-if="e.kindId" role="alert" class="text-bad">{{ e.kindId }}</p>
          <FormField v-slot="x" label="Tell us more" :error="e.problem"><textarea :id="x.id" v-model="f.problem" class="input min-h-24" maxlength="4000" /></FormField>
        </section>
        <section class="panel space-y-4 p-5 sm:p-6"><h2 class="text-lg font-semibold">Where and when</h2>
          <FormField v-slot="x" label="Address" :error="e.address"><textarea :id="x.id" v-model="f.address" class="input min-h-16" maxlength="500" autocomplete="street-address" /></FormField><TextField v-model="f.access" label="How do we get in?" maxlength="1000" help="Floor, bell, parking. Leave it empty when it is easy." />
          <div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-model="f.wishOn" type="date" label="Which day would you like?" :error="e.wishOn" /><FormField v-slot="x" label="Time of the day"><select :id="x.id" v-model="f.wishPart" class="input"><option value="ANY">Any time</option><option value="MORNING">Morning</option><option value="AFTERNOON">Afternoon</option></select></FormField></div>
        </section>
        <section class="panel space-y-4 p-5 sm:p-6"><h2 class="text-lg font-semibold">About you</h2>
          <div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-model="f.name" label="Your name" required maxlength="200" autocomplete="name" :error="e.name" /><TextField v-model="f.email" label="Your email" type="email" required maxlength="200" autocomplete="email" :error="e.email" /><TextField v-model="f.phone" label="Phone" type="tel" maxlength="50" autocomplete="tel" :error="e.phone" /></div>
          <div class="hidden" aria-hidden="true"><label>Website<input v-model="f.website" tabindex="-1" autocomplete="off"></label></div>
          <details v-if="p.terms"><summary class="cursor-pointer">Our terms</summary><p class="mt-2 whitespace-pre-line text-quiet">{{ p.terms }}</p></details>
          <label class="flex items-start gap-2"><input v-model="f.agreed" type="checkbox" class="mt-0.5"><span>{{ p.terms ? 'I agree to the terms, and you may keep these details for my visit' : 'You may keep these details for my visit' }}</span></label><p v-if="e.agreed" class="text-bad">{{ e.agreed }}</p>
          <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p><UButton type="submit" size="lg" :loading="form.busy.value">Ask for the visit</UButton>
        </section>
      </form>
    </template>
  </main>
</template>
