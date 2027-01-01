<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatDate } from '../../core/format'
import FileButton from '../../core/ui/FileButton.vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { shrink } from '../../core/ui/pictures'

/** Where customers and suppliers sign in and find what the company shares with them. */
interface Ask { key: string; title: string; kind: 'TEXT' | 'LONG' | 'DATE' | 'NUMBER' | 'TABLE' | 'CHOICE' | 'PHOTO'; required: boolean; value: string | null; choices: { value: string; title: string }[] }
interface Act { key: string; title: string; asks: Ask[] }
interface Item { id: string; title: string; date: string | null; amount: string | null; state: string; waiting: boolean; about: string[]; document: string | null; acts: Act[] }
interface View { company: string; name: string | null; contacts: { id: string; name: string }[]; contact: string | null; parts: { key: string; title: string; items: Item[] }[]; charts: { title: string; address: string }[] }
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const base = `/api/open/portal/${encodeURIComponent(route.params.company as string)}`
const contact = ref('')
const { data, error } = useQuery({ queryKey: computed(() => ['portal', base, contact.value]), queryFn: () => get<View>(contact.value ? `${base}?contact=${contact.value}` : base), retry: false, placeholderData: (old: View | undefined) => old })
watch(data, (d) => { if (d) document.title = `Your page at ${d.company}` }, { immediate: true })

const form = useForm()
const email = ref('')
const code = ref('')
const asked = ref(false)
const ask = () => form.submit(async () => { await post(`${base}/code`, { email: email.value }); asked.value = true })
const enter = () => form.submit(async () => { await post(`${base}/enter`, { email: email.value, code: code.value }); code.value = ''; asked.value = false; await client.invalidateQueries({ queryKey: ['portal'] }) })
async function leave() {
  await post(`${base}/leave`).catch(() => {})
  contact.value = ''
  client.removeQueries({ queryKey: ['portal'] })
  await client.refetchQueries({ queryKey: ['portal'] })
  location.reload()
}

const shown = computed(() => data.value?.parts.find((p) => p.key === route.query.part) ?? data.value?.parts[0])
const count = (items: Item[]) => items.filter((i) => i.waiting).length
const more = ref(20)
watch(() => shown.value?.key, () => (more.value = 20))
const said = ref('')
const doing = ref<{ item: Item; act: Act } | null>(null)
const values = ref<Record<string, string>>({})
const work = useForm()
function start(item: Item, act: Act) {
  work.problem.value = ''
  work.fields.value = {}
  values.value = Object.fromEntries(act.asks.map((a) => [a.key, a.value ?? '']))
  doing.value = { item, act }
}
async function readFile(key: string, event: Event) {
  const input = event.target as HTMLInputElement
  if (input.files?.[0]) values.value[key] = await input.files[0].text()
  input.value = ''
}
async function readPhoto(key: string, event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  work.fields.value = {}
  try { values.value[key] = await shrink(file, 1600) } catch { work.fields.value = { [key]: 'This is not a photo we can read. Try a JPEG or PNG.' } }
}
async function act() {
  const { item, act: chosen } = doing.value!
  const worked = await work.submit(async () => { said.value = (await post<{ text: string }>(`${base}/act`, { contact: data.value!.contact, part: shown.value!.key, item: item.id, act: chosen.key, values: values.value })).text })
  if (!worked) return
  doing.value = null
  await client.invalidateQueries({ queryKey: ['portal'] })
}
const opening = ref('')
const openForm = useForm()
async function open(item: Item) {
  opening.value = item.id
  await openForm.submit(async () => { location.href = (await post<{ url: string }>(`${base}/open`, { contact: data.value!.contact, part: shown.value!.key, item: item.id })).url })
  opening.value = ''
}
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-4xl px-4 py-8 sm:py-12">
    <div v-if="error" role="alert" class="panel mx-auto max-w-md p-6"><h1 class="text-lg font-semibold">This page is not available</h1><p class="mt-2 text-sm text-quiet">{{ error.message }}</p></div>
    <USkeleton v-else-if="!data" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <div v-else-if="!data.name" class="panel mx-auto mt-6 max-w-md p-6">
      <p class="text-sm text-quiet">{{ data.company }}</p>
      <h1 class="text-xl font-semibold tracking-tight">Sign in</h1>
      <form v-if="!asked" class="mt-4 space-y-4" novalidate @submit.prevent="ask">
        <p class="text-sm text-quiet">Enter the email address {{ data.company }} knows. We send you a code, so there is no password.</p>
        <TextField v-model="email" label="Email" type="email" autocomplete="email" required :error="form.fields.value.email" />
        <p v-if="form.problem.value && !form.fields.value.email" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" block :loading="form.busy.value">Send me a code</UButton>
      </form>
      <form v-else class="mt-4 space-y-4" novalidate @submit.prevent="enter">
        <p class="text-sm break-words text-quiet" role="status">If {{ email }} has access, a code is on its way. It works for 10 minutes.</p>
        <TextField v-model="code" label="Code from the email" inputmode="numeric" autocomplete="one-time-code" maxlength="6" required :error="form.fields.value.code" />
        <p v-if="form.problem.value && !form.fields.value.code" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" block :loading="form.busy.value">Sign in</UButton>
        <button type="button" class="link text-sm" @click="asked = false">Use another address or ask again</button>
      </form>
    </div>
    <template v-else>
      <header class="mb-6 flex flex-wrap items-end justify-between gap-3">
        <div class="min-w-0"><p class="text-sm text-quiet">{{ data.company }}</p><h1 class="text-2xl font-semibold tracking-tight break-words">Hello {{ data.name }}</h1></div>
        <div class="flex items-center gap-2">
          <select v-if="data.contacts.length > 1" class="input max-w-52" aria-label="Show papers of" :value="data.contact" @change="contact = ($event.target as HTMLSelectElement).value"><option v-for="c in data.contacts" :key="c.id" :value="c.id">{{ c.name }}</option></select>
          <UButton color="neutral" variant="outline" icon="i-lucide-log-out" @click="leave">Sign out</UButton>
        </div>
      </header>
      <p v-if="said" role="status" class="panel mb-4 flex items-start gap-2 p-4 text-sm"><UIcon name="i-lucide-circle-check" class="mt-0.5 size-4 shrink-0 text-success" />{{ said }}</p>
      <p v-if="openForm.problem.value" role="alert" class="mb-4 text-sm text-bad">{{ openForm.problem.value }}</p>
      <div v-if="data.charts.length" class="mb-6 grid gap-4" :class="data.charts.length > 1 && 'md:grid-cols-2'"><iframe v-for="c in data.charts" :key="c.address" :src="c.address" :title="c.title" class="panel h-80 w-full" loading="lazy" /></div>
      <p v-if="!shown && !data.charts.length" class="panel p-8 text-center text-quiet">Nothing is shared with you yet. Quotes, orders and invoices appear here.</p>
      <template v-else-if="shown">
        <nav class="mb-4 flex gap-1 overflow-x-auto border-b border-line" aria-label="Kinds of papers">
          <button v-for="p in data.parts" :key="p.key" type="button" class="flex shrink-0 items-center gap-1.5 border-b-2 px-3 py-2.5 text-sm" :class="p.key === shown.key ? 'border-brand font-medium text-brand' : 'border-transparent text-quiet hover:text-ink'" :aria-current="p.key === shown.key ? 'page' : undefined" @click="said = ''; router.replace({ query: { part: p.key } })">{{ p.title }}<span v-if="count(p.items)" class="rounded bg-brand px-1.5 text-xs text-white dark:text-black">{{ count(p.items) }}<span class="sr-only"> waiting for you</span></span></button>
        </nav>
        <ul class="space-y-3">
          <li v-for="i in shown.items.slice(0, more)" :key="i.id" class="panel p-4 sm:p-5">
            <div class="flex flex-wrap items-start justify-between gap-x-4 gap-y-1">
              <div class="min-w-0"><h2 class="font-semibold break-words">{{ i.title }}</h2><p class="text-sm text-quiet">{{ i.date ? formatDate(i.date) : '' }}</p></div>
              <div class="sm:text-right"><p v-if="i.amount" class="font-semibold tabular-nums">{{ i.amount }}</p><p class="text-sm" :class="i.waiting ? 'font-medium text-bad' : 'text-quiet'">{{ i.state }}</p></div>
            </div>
            <ul v-if="i.about.length" class="mt-2 text-sm"><li v-for="(a, n) in i.about" :key="n" class="break-words">{{ a }}</li></ul>
            <div v-if="i.document || i.acts.length" class="mt-3 flex flex-wrap gap-2">
              <UButton v-if="i.document" size="sm" :color="i.waiting ? 'primary' : 'neutral'" :variant="i.waiting ? 'solid' : 'outline'" :loading="opening === i.id" @click="open(i)">{{ i.waiting && !i.acts.some((a) => a.key === 'price') ? 'Open and answer' : 'Open' }}</UButton>
              <UButton v-for="a in i.acts" :key="a.key" size="sm" :color="i.waiting && !i.document ? 'primary' : 'neutral'" :variant="i.waiting && !i.document ? 'solid' : 'outline'" @click="start(i, a)">{{ a.title }}</UButton>
            </div>
          </li>
        </ul>
        <UButton v-if="shown.items.length > more" class="mt-4" color="neutral" variant="outline" @click="more += 20">Show more</UButton>
      </template>
    </template>
    <ModalDialog v-if="doing" :title="doing.act.title" @close="doing = null">
      <form class="space-y-4" novalidate @submit.prevent="act">
        <p class="text-sm text-quiet">{{ doing.item.title }}</p>
        <template v-for="a in doing.act.asks" :key="a.key">
          <FormField v-if="a.kind === 'LONG'" v-slot="x" :label="a.title" :required="a.required" :error="work.fields.value[a.key]"><textarea :id="x.id" v-model="values[a.key]" class="input min-h-24" maxlength="5000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
          <FormField v-else-if="a.kind === 'TABLE'" v-slot="x" :label="a.title" :required="a.required" :error="work.fields.value[a.key]">
            <textarea :id="x.id" v-model="values[a.key]" class="input min-h-40 font-mono text-xs whitespace-pre" maxlength="200000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" />
            <FileButton class="mt-2" accept=".csv,.txt,text/csv,text/plain" label="Choose a CSV file" @change="readFile(a.key, $event)" />
          </FormField>
          <FormField v-else-if="a.kind === 'CHOICE'" v-slot="x" :label="a.title" :required="a.required" :error="work.fields.value[a.key]"><select :id="x.id" v-model="values[a.key]" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby"><option value="">{{ a.required ? 'Choose' : 'No answer' }}</option><option v-for="c in a.choices" :key="c.value" :value="c.value">{{ c.title }}</option></select></FormField>
          <div v-else-if="a.kind === 'PHOTO'" class="space-y-2">
            <p class="text-sm font-medium">{{ a.title }}</p>
            <img v-if="values[a.key]" :src="`data:image/jpeg;base64,${values[a.key]}`" alt="The photo you chose" class="max-h-48 rounded-lg border border-line" />
            <div class="flex flex-wrap gap-2"><FileButton accept="image/*" :label="values[a.key] ? 'Choose another photo' : 'Choose a photo'" @change="readPhoto(a.key, $event)" /><UButton v-if="values[a.key]" color="neutral" variant="ghost" @click="values[a.key] = ''">Take it out</UButton></div>
            <p v-if="work.fields.value[a.key]" role="alert" class="text-sm text-bad">{{ work.fields.value[a.key] }}</p>
          </div>
          <TextField v-else :model-value="values[a.key] ?? ''" :label="a.title" :type="a.kind === 'DATE' ? 'date' : 'text'" :inputmode="a.kind === 'NUMBER' ? 'decimal' : undefined" :required="a.required" maxlength="200" :error="work.fields.value[a.key]" @update:model-value="values[a.key] = String($event ?? '')" />
        </template>
        <p v-if="work.problem.value && !Object.keys(work.fields.value).length" role="alert" class="text-sm text-bad">{{ work.problem.value }}</p>
        <UButton type="submit" :loading="work.busy.value">Send</UButton>
      </form>
    </ModalDialog>
  </main>
</template>
