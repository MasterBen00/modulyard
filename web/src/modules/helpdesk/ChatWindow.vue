<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import { useForm } from '../../core/ui/form'
import { attempt } from '../../core/ui/toast'

/** The small window in which a customer chats. It can stand inside any website. */
interface Said { customer: boolean; automatic: boolean; name: string | null; text: string; at: string }
interface Talk { state: string; messages: Said[]; here: boolean; typing: string | null }
const route = useRoute()
const company = route.params.company as string
const base = '/api/open/helpdesk'
const { data, error } = useQuery({ queryKey: ['help-chat', company], queryFn: () => get<{ company: string; here: boolean }>(`${base}/${encodeURIComponent(company)}/chat`), retry: false })
watch(data, (d) => { if (d) document.title = `Chat, ${d.company}` })

// Kept by this browser only, so a reload does not end the chat. Some browsers refuse that inside other websites.
const key = `chat ${company}`
const stored = () => { try { return localStorage.getItem(key) ?? '' } catch { return '' } }
const keep = (value: string) => { try { if (value) localStorage.setItem(key, value); else localStorage.removeItem(key) } catch { /* then it lasts until the window closes */ } }
const token = ref(stored())
const talk = ref<Talk>()
const list = ref<HTMLElement>()
const text = ref('')
const typedAt = ref(0)
let timer = 0
let gone = false
async function look() {
  clearTimeout(timer)
  if (!token.value || gone) return
  if (!document.hidden) {
    try {
      const before = talk.value?.messages.length ?? 0
      talk.value = await post<Talk>(`${base}/t/${token.value}/chat`, { writing: !!text.value.trim() && Date.now() - typedAt.value < 10_000 })
      if (talk.value.messages.length !== before) { await nextTick(); list.value?.scrollTo({ top: list.value.scrollHeight }) }
    } catch (e) {
      if ((e as { status?: number }).status === 404) { token.value = ''; keep(''); talk.value = undefined; return }
    }
  }
  clearTimeout(timer)
  if (!gone) timer = window.setTimeout(look, 3500)
}
onMounted(() => { document.addEventListener('visibilitychange', look); void look() })
onBeforeUnmount(() => { gone = true; clearTimeout(timer); document.removeEventListener('visibilitychange', look) })

const hello = ref({ name: '', email: '', text: '', website: '' })
const start = useForm()
async function begin() {
  const page = typeof route.query.page === 'string' ? route.query.page : null
  if (!(await start.submit(async () => { token.value = (await post<{ token: string }>(`${base}/${encodeURIComponent(company)}/chat`, { ...hello.value, page })).token }))) return
  keep(token.value)
  await look()
}
const sending = ref(false)
async function send() {
  const said = text.value.trim()
  if (!said || sending.value) return
  sending.value = true
  if (await attempt(() => post(`${base}/t/${token.value}/reply`, { text: said }))) text.value = ''
  sending.value = false
  await look()
}
const done = computed(() => ['SOLVED', 'CLOSED'].includes(talk.value?.state ?? ''))
function fresh() { token.value = ''; talk.value = undefined; keep(''); hello.value.text = '' }
const time = (at: string) => new Date(at).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })
const here = computed(() => talk.value?.here ?? data.value?.here ?? false)
</script>

<template>
  <main class="mx-auto flex h-dvh max-w-xl flex-col bg-panel text-sm">
    <div v-if="error" role="alert" class="p-6"><h1>This chat is not available.</h1></div>
    <template v-else-if="data">
      <header class="border-b border-line px-4 py-3"><h1 class="font-semibold">{{ data.company }}</h1><p class="flex items-center gap-1.5 text-quiet"><span class="size-2 rounded-full" :class="here ? 'bg-success' : 'bg-edge'" />{{ here ? 'We are here' : 'Nobody is here right now. We answer by email.' }}</p></header>
      <form v-if="!token" class="flex-1 space-y-4 overflow-y-auto p-4" novalidate @submit.prevent="begin">
        <FormField v-slot="x" label="Your name" required :error="start.fields.value.name"><input :id="x.id" v-model="hello.name" class="input" autocomplete="name" maxlength="100" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <FormField v-slot="x" label="Email" required help="For the answer, when you have to leave." :error="start.fields.value.email"><input :id="x.id" v-model="hello.email" type="email" class="input" autocomplete="email" maxlength="254" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <FormField v-slot="x" label="Your question" required :error="start.fields.value.text"><textarea :id="x.id" v-model="hello.text" class="input min-h-24" maxlength="5000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <div class="hidden" aria-hidden="true"><label>Leave this empty<input v-model="hello.website" name="website" tabindex="-1" autocomplete="off" /></label></div>
        <p v-if="start.problem.value && !Object.keys(start.fields.value).length" role="alert" class="text-bad">{{ start.problem.value }}</p>
        <UButton type="submit" icon="i-lucide-send" :loading="start.busy.value">Start the chat</UButton>
      </form>
      <template v-else>
        <div ref="list" class="flex-1 space-y-3 overflow-y-auto p-4" role="log" aria-label="Messages">
          <div v-for="(m, i) in talk?.messages" :key="i" class="flex flex-col" :class="m.customer ? 'items-end' : 'items-start'">
            <p class="max-w-[85%] rounded-2xl px-3.5 py-2 break-words whitespace-pre-wrap" :class="m.customer ? 'bg-brand text-white dark:text-black' : 'bg-raised'">{{ m.text }}</p>
            <p class="mt-0.5 px-1 text-xs text-quiet">{{ m.customer ? '' : m.automatic ? `${data.company}, ` : `${m.name?.split(' ')[0] ?? data.company}, ` }}{{ time(m.at) }}</p>
          </div>
          <p v-if="talk?.typing" role="status" class="text-quiet">{{ talk.typing }} is typing…</p>
        </div>
        <div v-if="done" class="border-t border-line p-4"><p class="mb-2">This chat has ended.</p><UButton color="neutral" variant="outline" @click="fresh">Ask something new</UButton></div>
        <form v-else class="flex items-end gap-2 border-t border-line p-3" @submit.prevent="send"><textarea v-model="text" class="input max-h-32 min-h-11 flex-1" rows="1" maxlength="5000" aria-label="Your message" placeholder="Write a message" @input="typedAt = Date.now()" @keydown.enter.exact.prevent="send" /><UButton type="submit" icon="i-lucide-send" size="lg" aria-label="Send" :disabled="!text.trim() || sending" /></form>
      </template>
    </template>
  </main>
</template>
