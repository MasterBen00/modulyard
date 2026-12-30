<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, nextTick, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post, remove } from '../api'
import { formatMoment } from '../format'
import { can } from '../session'
import { attempt } from '../ui/toast'
import { blocks } from './answer'
import PieceText from './PieceText.vue'

interface Suggestion { id: string; kind: 'CREATE' | 'CHANGE' | 'ACTION' | 'REPORT'; type: string; record: string | null; title: string; lines: { title: string; before: string | null; after: string }[]; status: 'WAITING' | 'DONE' | 'REFUSED' }
interface Talk { id: string; title: string; said: { by: 'PERSON' | 'HELPER'; text: string; at: string; suggestions: string[] }[]; suggestions: Suggestion[]; working: boolean; step: string | null; error: string | null }
const emit = defineEmits<{ close: [] }>()
const route = useRoute()
const router = useRouter()
const placeOf = (type: string, id: string) => (type === 'reports.saved' ? `/reports/own/${id}` : `/r/${type}/${id}`)
const client = useQueryClient()
const talk = ref<string | null>(null)
const older = ref(false)
const text = ref('')
const busy = ref(false)
const end = ref<HTMLElement>()
const overview = useQuery({ queryKey: ['helper'], queryFn: () => get<{ ready: boolean; talks: { id: string; title: string; at: string }[] }>('/api/helper') })
const { data } = useQuery({
  queryKey: ['helper', talk], queryFn: () => get<Talk>(`/api/helper/talks/${talk.value}`), enabled: computed(() => !!talk.value),
  refetchInterval: (query) => query.state.data?.working ? 1000 : false,
})
const now = computed(() => talk.value ? data.value : undefined)
const working = computed(() => !!now.value?.working)
const open = computed(() => {
  const { type, id } = route.params
  return route.path.startsWith('/r/') && typeof id === 'string' && /^[0-9a-f-]{36}$/.test(id) ? { type: String(type), id } : null
})
const ideas = computed(() => open.value
  ? ['Sum up this record for me', 'What should happen next here?', 'Draft an email about this']
  : ['What needs my attention today?', 'Who owes us the most money?', 'How did this month go compared with the last one?'])
/** What it suggested before something went wrong has no answer to stand under. */
const loose = computed(() => now.value?.suggestions.filter((s) => !now.value!.said.some((x) => x.suggestions.includes(s.id))) ?? [])
const of = (ids: string[]) => now.value?.suggestions.filter((s) => ids.includes(s.id)) ?? []

watch(() => [now.value?.said.length, working.value, now.value?.step], () => nextTick(() => end.value?.scrollIntoView({ block: 'end' })))
watch(working, (on) => { if (!on) void overview.refetch() })

async function ask(question = text.value) {
  if (!question.trim() || busy.value || working.value) return
  busy.value = true
  await attempt(async () => {
    const { id } = await post<{ id: string }>('/api/helper/ask', { talk: talk.value, text: question, type: open.value?.type, id: open.value?.id })
    text.value = ''
    talk.value = id
    await client.invalidateQueries({ queryKey: ['helper', id] })
  })
  busy.value = false
}
async function decide(s: Suggestion, yes: boolean) {
  busy.value = true
  await attempt(async () => {
    const done = await post<{ type: string; id: string } | undefined>(`/api/helper/suggestions/${s.id}/${yes ? 'accept' : 'refuse'}`)
    // Lists and pages behind the panel show the change at once.
    if (yes) await client.invalidateQueries()
    if (done && (s.kind === 'CREATE' || s.kind === 'REPORT')) await router.push(placeOf(done.type, done.id))
  }, yes ? 'Done' : undefined)
  await client.invalidateQueries({ queryKey: ['helper'] })
  busy.value = false
}
const stop = async () => { await attempt(() => post(`/api/helper/talks/${talk.value}/stop`)); await client.invalidateQueries({ queryKey: ['helper'] }) }
const show = (id: string | null) => { talk.value = id; older.value = false }
async function forget(id: string) {
  if (await attempt(() => remove(`/api/helper/talks/${id}`))) { if (talk.value === id) talk.value = null; await overview.refetch() }
}
</script>

<template>
  <section class="flex h-full flex-col" aria-label="AI helper">
    <header class="flex h-14 shrink-0 items-center gap-1 border-b border-line px-4">
      <h2 class="mr-auto flex items-center gap-2 font-semibold"><UIcon name="i-lucide-sparkles" class="size-4 text-brand" />AI helper</h2>
      <UButton v-if="talk || older" color="neutral" variant="ghost" icon="i-lucide-square-pen" aria-label="New conversation" @click="show(null)" />
      <UButton v-if="overview.data.value?.talks.length" color="neutral" variant="ghost" icon="i-lucide-history" aria-label="Earlier conversations" :aria-pressed="older" @click="older = !older" />
      <UButton color="neutral" variant="ghost" icon="i-lucide-x" aria-label="Close the helper" @click="emit('close')" />
    </header>
    <ul v-if="older" class="flex-1 divide-y divide-line overflow-y-auto text-sm" aria-label="Earlier conversations">
      <li v-for="t in overview.data.value?.talks" :key="t.id" class="flex items-center gap-2 pr-2 hover:bg-raised/60">
        <button type="button" class="min-w-0 flex-1 px-4 py-3 text-left" @click="show(t.id)"><span class="block truncate font-medium">{{ t.title }}</span><span class="text-quiet">{{ formatMoment(t.at) }}</span></button>
        <UButton color="neutral" variant="ghost" icon="i-lucide-trash-2" :aria-label="`Delete ${t.title}`" @click="forget(t.id)" />
      </li>
    </ul>
    <template v-else>
      <div class="flex-1 space-y-4 overflow-y-auto px-4 py-4 text-sm" aria-live="polite">
        <p v-if="overview.error.value" role="alert" class="text-bad">{{ overview.error.value.message }}</p>
        <UEmpty v-else-if="overview.data.value && !overview.data.value.ready" icon="i-lucide-plug" title="No AI service is connected" :description="can('platform.connections.manage') ? 'Connect Claude with your own key. You choose how much it may cost in a month.' : 'Ask somebody who looks after your connections.'" variant="naked">
          <template v-if="can('platform.connections.manage')" #actions><UButton to="/settings/connections" icon="i-lucide-plug">Connections</UButton></template>
        </UEmpty>
        <template v-else-if="!talk && overview.data.value">
          <p>It finds and explains what is in the app, builds reports, and drafts texts and changes. It sees what you may see, without wages and other private details. Nothing changes before you accept it.</p>
          <div class="flex flex-col items-start gap-2"><button v-for="idea in ideas" :key="idea" type="button" class="rounded-full border border-line px-3 py-1.5 text-left hover:border-edge hover:bg-raised/60" @click="ask(idea)">{{ idea }}</button></div>
        </template>
        <template v-for="(s, i) in now?.said" :key="i">
          <p v-if="s.by === 'PERSON'" class="ml-auto w-fit max-w-[85%] rounded-2xl rounded-br-sm bg-brand/10 px-3 py-2 break-words whitespace-pre-line">{{ s.text }}</p>
          <div v-else class="space-y-3 break-words">
            <template v-for="(b, n) in blocks(s.text)" :key="n">
              <p v-if="b.kind === 'text'"><template v-for="(line, l) in b.lines" :key="l"><br v-if="l" /><PieceText :of="line" /></template></p>
              <ul v-else-if="b.kind === 'list'" class="list-disc space-y-1 pl-5"><li v-for="(item, l) in b.items" :key="l"><PieceText :of="item" /></li></ul>
              <div v-else class="overflow-x-auto rounded-lg border border-line"><table class="table"><thead><tr><th v-for="(c, l) in b.head" :key="l" scope="col"><PieceText :of="c" /></th></tr></thead><tbody><tr v-for="(row, l) in b.rows" :key="l"><td v-for="(c, m) in row" :key="m"><PieceText :of="c" /></td></tr></tbody></table></div>
            </template>
          </div>
          <template v-if="s.suggestions.length"><div v-for="x in of(s.suggestions)" :key="x.id" class="panel p-3" role="group" :aria-label="x.title">
            <p class="font-medium">{{ x.title }}</p>
            <dl class="mt-2 space-y-2"><div v-for="line in x.lines" :key="line.title"><dt class="text-quiet">{{ line.title }}</dt><dd class="break-words whitespace-pre-line"><template v-if="line.before"><del class="text-quiet">{{ line.before }}</del>{{ ' ' }}</template>{{ line.after || 'Empty' }}</dd></div></dl>
            <div v-if="x.status === 'WAITING'" class="mt-3 flex gap-2"><UButton size="sm" icon="i-lucide-check" :disabled="busy" @click="decide(x, true)">{{ x.kind === 'REPORT' ? 'Keep this report' : 'Accept' }}</UButton><UButton size="sm" color="neutral" variant="outline" :disabled="busy" @click="decide(x, false)">Refuse</UButton></div>
            <p v-else class="mt-3 text-quiet">{{ x.status === 'REFUSED' ? 'Refused' : 'Done' }}<template v-if="x.status === 'DONE' && x.record">. <RouterLink :to="placeOf(x.type, x.record)" class="link">Open it</RouterLink></template></p>
          </div></template>
        </template>
        <p v-if="loose.length && !working" class="text-quiet">It also suggested: {{ loose.map((s) => s.title).join(', ') }}. Ask again to decide about it.</p>
        <p v-if="working" role="status" class="flex items-center gap-2 text-quiet"><UIcon name="i-lucide-loader-circle" class="size-4 animate-spin" />{{ now?.step ?? 'Thinking' }}…</p>
        <p v-if="now?.error" role="alert" class="text-bad">{{ now.error }}</p>
        <div ref="end" />
      </div>
      <form v-if="overview.data.value?.ready" class="shrink-0 border-t border-line p-3" @submit.prevent="ask()">
        <textarea v-model="text" class="input resize-none" rows="3" maxlength="8000" aria-label="Your question" :placeholder="open ? 'Ask about this record, or anything else' : 'Ask something'" @keydown.enter.exact="(e) => { if (!e.isComposing) { e.preventDefault(); ask() } }" />
        <div class="mt-2 flex items-center justify-between gap-2"><span class="text-xs text-quiet">It can be wrong. Check what matters.</span><UButton v-if="working" type="button" color="neutral" variant="outline" icon="i-lucide-square" @click="stop">Stop</UButton><UButton v-else type="submit" icon="i-lucide-send-horizontal" :disabled="busy || !text.trim()">Ask</UButton></div>
      </form>
    </template>
  </section>
</template>
