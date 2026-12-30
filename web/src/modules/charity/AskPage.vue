<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { amountOf } from './kit'

/** Asking for help. Only few people inside can read what is sent from here. */
const path = `/api/open/charity/${useRoute().params.company as string}/help`
const { data: p, error } = useQuery({ queryKey: ['open-help', path], retry: false, queryFn: async () => { const x = await get<{ company: string; currency: string }>(path); document.title = `Ask for help, ${x.company}`; return x } })
const v = ref({ name: '', email: '', phone: '', address: '', people: '', kind: '', needs: '', asked: '', agreed: false, website: '' })
const number = ref('')
const form = useForm()
const said = (s: string) => s.trim() || null
async function send() {
  const x = v.value
  await form.submit(async () => { number.value = (await post<{ key: string }>(path, { ...x, phone: said(x.phone), address: said(x.address), kind: said(x.kind), people: x.people.trim() ? (/^\d{1,3}$/.test(x.people.trim()) ? Number(x.people) : -1) : null, asked: x.asked.trim() ? (amountOf(x.asked) ?? -1) : null })).key })
}
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-2xl space-y-6 px-4 py-8 text-sm sm:py-12">
    <div v-if="error && !p" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">We cannot find this page</h1><p class="mt-2 text-quiet">Please call or visit us.</p></div>
    <USkeleton v-else-if="!p" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <section v-else-if="number" class="panel p-6" role="status"><h1 class="text-xl font-semibold">We have your request</h1><p class="mt-2 text-base">Its number is <b>{{ number }}</b>. We read it soon and write to you.</p></section>
    <template v-else><header><p class="text-quiet">{{ p.company }}</p><h1 class="text-3xl font-semibold tracking-tight">Ask us for help</h1><p class="mt-2 max-w-prose text-base">Tell us what you need. Only the people who decide about help read it.</p></header>
      <form class="panel space-y-4 p-5" novalidate @submit.prevent="send"><FormField v-slot="x" label="What do you need?" required :error="form.fields.value.needs"><textarea :id="x.id" v-model="v.needs" class="input min-h-32" maxlength="4000" /></FormField><div class="grid grid-cols-1 gap-4 sm:grid-cols-2"><TextField v-model="v.kind" label="In one word" maxlength="100" help="Such as food, rent, heating." /><TextField v-model="v.asked" :label="`Amount, in ${p.currency}`" inputmode="decimal" help="If it is about money." :error="form.fields.value.amount" /><TextField v-model="v.name" label="Your name" required maxlength="200" autocomplete="name" :error="form.fields.value.name" /><TextField v-model="v.email" type="email" label="Email" required maxlength="200" autocomplete="email" :error="form.fields.value.email" /><TextField v-model="v.phone" type="tel" label="Phone" maxlength="40" autocomplete="tel" :error="form.fields.value.phone" /><TextField v-model="v.people" label="How many people is it for?" inputmode="numeric" :error="form.fields.value.people" /></div><FormField v-slot="x" label="Address" :error="form.fields.value.address"><textarea :id="x.id" v-model="v.address" class="input min-h-16" maxlength="500" autocomplete="street-address" /></FormField><input v-model="v.website" class="hidden" tabindex="-1" autocomplete="off" aria-hidden="true">
        <div><label class="flex items-start gap-2"><input v-model="v.agreed" type="checkbox" class="mt-0.5"><span>{{ p.company }} may keep these details to help me.</span></label><p v-if="form.fields.value.agreed" class="mt-1 text-bad">{{ form.fields.value.agreed }}</p></div><p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><UButton type="submit" size="lg" :loading="form.busy.value">Send it</UButton></form></template>
  </main>
</template>
