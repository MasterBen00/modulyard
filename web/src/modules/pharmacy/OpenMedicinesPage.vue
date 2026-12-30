<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate, formatMoment } from '../../core/format'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'

/** The page of a patient. Nothing is shown before the day of birth is right, and it is asked again after a reload. */
interface Medicine { name: string; dose: string }
interface Page {
  company: string; name: string; ready: { number: string; medicines: Medicine[]; toPay: string | null; controlled: boolean }[]
  prescriptions: { id: string; number: string; doctor: string; validUntil: string; usedUp: string | null; medicines: Medicine[]; canAsk: boolean; asked: boolean; busy: boolean }[]
  questions: { about: string; text: string | null; answer: string | null; at: string }[]
}
const route = useRoute()
const path = `/api/open/pharmacy/${route.params.company as string}/${route.params.key as string}`
const { data: hello, error } = useQuery({ queryKey: ['open-medicines', path], queryFn: () => get<{ company: string; known: boolean }>(path), retry: false })
const bornOn = ref('')
const page = ref<Page | null>(null)
const text = ref('')
const sent = ref('')
const door = useForm()
const form = useForm()
const look = async () => { page.value = await post<Page>(`${path}/look`, { bornOn: bornOn.value || null }) }
const ask = async (prescription: string | null) => {
  sent.value = ''
  if (await form.submit(async () => { await post(`${path}/ask`, { bornOn: bornOn.value, prescription, text: prescription ? null : text.value }); await look() })) { sent.value = prescription ? 'Thank you. We make it ready and write to you.' : 'Thank you. We write to you when we answered.'; if (!prescription) text.value = '' }
}
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-2xl space-y-5 px-4 py-6 text-sm sm:py-10">
    <div v-if="error" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">We cannot find this page</h1><p class="mt-2 text-quiet">Open the link in our newest message again, or ask us for a new one.</p></div>
    <USkeleton v-else-if="!hello" class="h-72 w-full rounded-xl" aria-label="Loading" />
    <template v-else-if="!page">
      <header><p class="text-quiet">{{ hello.company }}</p><h1 class="text-2xl font-semibold tracking-tight">Your medicines</h1></header>
      <p v-if="!hello.known" class="panel p-5">We do not know your day of birth yet. Please tell us when you visit, and this page opens for you.</p>
      <form v-else class="panel space-y-4 p-5" novalidate @submit.prevent="door.submit(look)"><p>This is about your health, so we ask who you are.</p><TextField v-model="bornOn" type="date" label="Your day of birth" required autocomplete="bday" :error="door.fields.value.bornOn" /><p v-if="door.problem.value && !door.fields.value.bornOn" role="alert" class="text-bad">{{ door.problem.value }}</p><UButton type="submit" size="lg" :loading="door.busy.value">Show my medicines</UButton></form>
    </template>
    <template v-else>
      <header><p class="text-quiet">{{ page.company }}</p><h1 class="text-2xl font-semibold tracking-tight">Hello {{ page.name }}</h1></header>
      <p v-if="sent" role="status" class="rounded-md bg-success/10 p-3">{{ sent }}</p>
      <section v-if="page.ready.length" class="panel p-5" aria-label="Lies ready for you"><h2 class="text-lg font-semibold">Lies ready for you</h2><ul class="divide-y divide-line"><li v-for="r in page.ready" :key="r.number" class="py-3 last:pb-0"><p v-for="m in r.medicines" :key="m.name" class="font-medium">{{ m.name }}</p><p class="mt-1 text-quiet">{{ r.toPay ? `Please bring ${r.toPay}. ` : '' }}{{ r.controlled ? 'Bring your passport or identity card.' : 'Bring something that shows who you are.' }}</p></li></ul></section>
      <section class="panel p-5" aria-label="Your prescriptions"><h2 class="text-lg font-semibold">Your prescriptions</h2><p v-if="!page.prescriptions.length" class="mt-2 text-quiet">There is none that can be used now. Ask your doctor for a new one.</p>
        <ul class="divide-y divide-line"><li v-for="r in page.prescriptions" :key="r.id" class="space-y-2 py-4 last:pb-0"><div v-for="m in r.medicines" :key="m.name"><p class="font-medium">{{ m.name }}</p><p>{{ m.dose }}</p></div><p class="text-quiet">{{ r.number }} of {{ r.doctor }}, valid until {{ formatDate(r.validUntil) }}<template v-if="r.usedUp">. Used up around {{ formatDate(r.usedUp) }}</template></p>
          <UButton v-if="r.canAsk" color="neutral" variant="outline" class="min-h-11" :loading="form.busy.value" :aria-label="`I need more of ${r.number}`" @click="ask(r.id)">I need more</UButton><p v-else class="flex items-center gap-2"><UIcon name="i-lucide-clock" class="size-4" />{{ r.busy ? 'We are making it ready.' : 'You asked for more. We answer soon.' }}</p></li></ul></section>
      <section v-if="page.questions.length" class="panel p-5" aria-label="Your questions"><h2 class="text-lg font-semibold">Your questions</h2><ul class="divide-y divide-line"><li v-for="q in page.questions" :key="q.at" class="py-3 last:pb-0"><p class="text-quiet">{{ formatMoment(q.at) }}</p><p v-if="q.text" class="whitespace-pre-line">{{ q.text }}</p><p v-if="q.answer" class="mt-1 whitespace-pre-line rounded-md bg-canvas p-3">{{ q.answer }}</p><p v-else class="text-quiet">We answer soon.</p></li></ul></section>
      <form class="panel space-y-3 p-5" novalidate @submit.prevent="ask(null)"><label class="block"><span class="mb-1.5 block text-base font-semibold">Ask the pharmacist</span><span class="mb-2 block text-quiet">Not for emergencies. Call the emergency number if somebody is in danger.</span><textarea v-model="text" class="input min-h-24" maxlength="2000" aria-label="Your question" /></label><p v-if="form.problem.value" role="alert" class="text-bad">{{ form.fields.value.text ?? form.problem.value }}</p><UButton type="submit" :loading="form.busy.value">Send</UButton></form>
    </template>
  </main>
</template>
