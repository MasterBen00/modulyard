<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt } from '../../core/ui/toast'

/** Where anybody reports something that is wrong, and comes back with a code. */
interface Followed { number: string; state: 'NEW' | 'WORKING' | 'CLOSED'; outcome: string | null; messages: { mine: boolean; text: string; at: string }[] }
const base = `/api/open/concerns/${encodeURIComponent(useRoute().params.company as string)}`
const { data, error } = useQuery({ queryKey: ['concern-page', base], queryFn: () => get<{ company: string; intro: string | null }>(base), retry: false })
watch(data, (d) => { if (d) document.title = `Report a concern, ${d.company}` }, { immediate: true })

const SUBJECTS = [['SAFETY', 'Safety and health'], ['FRAUD', 'Fraud, theft or bribes'], ['TREATMENT', 'How people are treated'], ['LAW', 'Breaking a law or rule'], ['DATA', 'Private data'], ['OTHER', 'Something else']] as const
const STATES = { NEW: 'We have it and will look into it soon.', WORKING: 'Somebody is looking into it.', CLOSED: 'This report is closed.' }
const form = useForm()
const wish = ref({ subject: '', text: '', sender: '', reach: '', website: '' })
const sent = ref<{ number: string; code: string } | null>(null)
const send = () => form.submit(async () => { sent.value = await post(base, { ...wish.value, sender: wish.value.sender || null, reach: wish.value.reach || null }) })
const copy = () => attempt(() => navigator.clipboard.writeText(sent.value!.code), 'Copied')

const coming = useForm()
const code = ref('')
const found = ref<Followed | null>(null)
const more = ref('')
const follow = () => coming.submit(async () => { found.value = await post<Followed>(`${base}/follow`, { code: code.value }) })
const write = () => coming.submit(async () => { found.value = await post<Followed>(`${base}/more`, { code: code.value, text: more.value }); more.value = '' })
const waiting = computed(() => found.value && found.value.state !== 'CLOSED')
const when = (moment: string) => new Intl.DateTimeFormat('en-GB', { dateStyle: 'medium', timeStyle: 'short' }).format(new Date(moment))
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-2xl space-y-6 px-4 py-8 sm:py-12">
    <div v-if="error" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This page is not open</h1><p class="mt-2 text-sm text-quiet">Check the address, or ask the company.</p></div>
    <USkeleton v-else-if="!data" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header>
        <p class="text-sm text-quiet">{{ data.company }}</p>
        <h1 class="text-2xl font-semibold tracking-tight">Report a concern</h1>
        <p v-if="data.intro" class="mt-2 whitespace-pre-line break-words">{{ data.intro }}</p>
      </header>
      <section v-if="sent" class="panel space-y-3 p-5 sm:p-6" aria-label="Sent">
        <h2 class="text-lg font-semibold">Thank you. We have your report.</h2>
        <p>Write down this code. It is the only way to read our answer, and we cannot give it to you again.</p>
        <div class="flex flex-wrap items-center gap-3"><code class="rounded-lg bg-raised px-3 py-2 text-lg font-semibold tracking-wide" aria-label="Your code">{{ sent.code }}</code><UButton color="neutral" variant="outline" icon="i-lucide-copy" @click="copy">Copy</UButton></div>
        <p class="text-sm text-quiet">Come back to this page in some days and enter the code.</p>
      </section>
      <form v-else-if="!found" class="panel space-y-4 p-5 sm:p-6" novalidate @submit.prevent="send">
        <div class="rounded-lg bg-raised p-3 text-sm">
          <p class="font-medium">You do not have to say who you are.</p>
          <p class="mt-1 text-quiet">We keep what you write here and the time. We do not keep your network address, your device or your login. The network you use, for example at work, may still know that you opened this page. Your own phone and connection are safer.</p>
        </div>
        <FormField v-slot="x" label="What is it about?" required :error="form.fields.value.subject"><select :id="x.id" v-model="wish.subject" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby"><option value="" disabled>Choose</option><option v-for="s in SUBJECTS" :key="s[0]" :value="s[0]">{{ s[1] }}</option></select></FormField>
        <FormField v-slot="x" label="What happened?" required help="Where, when, and who knows about it. Leave out what would show who you are, if you want to stay unknown." :error="form.fields.value.text"><textarea :id="x.id" v-model="wish.text" class="input min-h-40" rows="8" maxlength="10000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <TextField v-model="wish.sender" label="Your name, if you want to give it" maxlength="200" autocomplete="off" :error="form.fields.value.sender" />
        <TextField v-model="wish.reach" label="How we can reach you, if you want that" maxlength="200" autocomplete="off" :error="form.fields.value.reach" />
        <div class="hidden" aria-hidden="true"><input v-model="wish.website" tabindex="-1" autocomplete="off" aria-label="Leave this empty" /></div>
        <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Send report</UButton>
      </form>
      <section v-if="!sent" class="panel space-y-4 p-5 sm:p-6" aria-label="Your earlier report">
        <h2 class="font-semibold">{{ found ? `Report ${found.number}` : 'Did you report something before?' }}</h2>
        <form v-if="!found" class="space-y-4" novalidate @submit.prevent="follow">
          <TextField v-model="code" label="Your code" required maxlength="100" autocomplete="off" :error="coming.fields.value.code ?? coming.problem.value" />
          <UButton type="submit" color="neutral" variant="outline" :loading="coming.busy.value">Read the answer</UButton>
        </form>
        <template v-else>
          <p>{{ STATES[found.state] }}</p>
          <p v-if="found.outcome" class="whitespace-pre-line break-words">{{ found.outcome }}</p>
          <ul v-if="found.messages.length" class="space-y-3 text-sm">
            <li v-for="(m, i) in found.messages" :key="i" class="rounded-lg px-3 py-2" :class="m.mine ? 'bg-raised' : 'border border-line'"><p class="text-xs text-quiet">{{ m.mine ? 'You' : data.company }}, {{ when(m.at) }}</p><p class="whitespace-pre-line break-words">{{ m.text }}</p></li>
          </ul>
          <form v-if="waiting" class="space-y-3" novalidate @submit.prevent="write">
            <FormField v-slot="x" label="Write more" :error="coming.fields.value.text"><textarea :id="x.id" v-model="more" class="input min-h-24" rows="4" maxlength="10000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
            <p v-if="coming.problem.value && !coming.fields.value.text" role="alert" class="text-sm text-bad">{{ coming.problem.value }}</p>
            <UButton type="submit" :loading="coming.busy.value">Send</UButton>
          </form>
        </template>
      </section>
    </template>
  </main>
</template>
