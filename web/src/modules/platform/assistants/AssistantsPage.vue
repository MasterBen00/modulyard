<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, nextTick, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post, remove } from '../../../core/api'
import { formatMoment } from '../../../core/format'
import PageHeader from '../../../core/ui/PageHeader.vue'
import { attempt } from '../../../core/ui/toast'

interface Suggestion { id: string; assistant: string; kind: 'CREATE' | 'CHANGE' | 'ACTION' | 'REPORT'; type: string; record: string | null; title: string; lines: { title: string; before: string | null; after: string }[]; status: 'WAITING' | 'DONE' | 'REFUSED'; at: string }
const route = useRoute()
const client = useQueryClient()
const mine = useQuery({ queryKey: ['assistants'], queryFn: () => get<{ address: string; assistants: { id: string; name: string; place: string; connectedAt: string; lastUsedAt: string | null }[] }>('/api/assistants') })
const suggestions = useQuery({ queryKey: ['assistants', 'suggestions'], queryFn: () => get<Suggestion[]>('/api/assistants/suggestions'), refetchInterval: 15_000 })
const waiting = computed(() => suggestions.data.value?.filter((s) => s.status === 'WAITING') ?? [])
const decided = computed(() => suggestions.data.value?.filter((s) => s.status !== 'WAITING') ?? [])
const busy = ref(false)
const placeOf = (s: Suggestion) => (s.type === 'reports.saved' ? `/reports/own/${s.record}` : `/r/${s.type}/${s.record}`)
const copy = (text: string) => attempt(() => navigator.clipboard.writeText(text), 'Copied')

// The link that the assistant gave leads to one suggestion.
watch(() => !!suggestions.data.value, (there) => { if (there && route.query.open) void nextTick(() => document.getElementById(`s-${String(route.query.open)}`)?.scrollIntoView({ block: 'center' })) }, { immediate: true })

async function decide(s: Suggestion, yes: boolean) {
  busy.value = true
  await attempt(() => post(`/api/assistants/suggestions/${s.id}/${yes ? 'accept' : 'refuse'}`), yes ? 'Done' : 'Refused')
  await client.invalidateQueries()
  busy.value = false
}
const disconnect = async (id: string) => { await attempt(() => remove(`/api/assistants/${id}`), 'Disconnected'); await mine.refetch() }
</script>

<template>
  <PageHeader title="Your assistants" />
  <div class="max-w-3xl space-y-8 text-sm">
    <p v-if="mine.error.value || suggestions.error.value" role="alert" class="text-bad">{{ (mine.error.value ?? suggestions.error.value)?.message }}</p>
    <section v-if="waiting.length" aria-labelledby="waiting" class="space-y-3">
      <h2 id="waiting" class="text-base font-semibold">Waiting for your yes</h2>
      <article v-for="s in waiting" :id="`s-${s.id}`" :key="s.id" class="panel p-4" :class="route.query.open === s.id && 'ring-2 ring-brand'" :aria-label="s.title">
        <h3 class="font-medium">{{ s.title }}</h3>
        <p class="text-quiet">{{ s.assistant }}, {{ formatMoment(s.at) }}<template v-if="s.record">. <RouterLink :to="placeOf(s)" class="link">Open the record</RouterLink></template></p>
        <dl class="mt-3 space-y-2"><div v-for="line in s.lines" :key="line.title"><dt class="text-quiet">{{ line.title }}</dt><dd class="break-words whitespace-pre-line"><template v-if="line.before"><del class="text-quiet">{{ line.before }}</del>{{ ' ' }}</template>{{ line.after || 'Empty' }}</dd></div></dl>
        <div class="mt-4 flex gap-2"><UButton icon="i-lucide-check" :disabled="busy" @click="decide(s, true)">{{ s.kind === 'REPORT' ? 'Keep this report' : 'Accept' }}</UButton><UButton color="neutral" variant="outline" :disabled="busy" @click="decide(s, false)">Refuse</UButton></div>
      </article>
    </section>
    <section aria-labelledby="connect" class="space-y-3">
      <h2 id="connect" class="text-base font-semibold">Connect an assistant</h2>
      <p>Use Claude, ChatGPT or another AI assistant that you already have. Ask it “Which invoices are late?” or “Make a quote for this customer”. It sees what you may see, without wages and other private details, and changes nothing before you accept it here.</p>
      <div v-if="mine.data.value" class="flex items-center gap-2"><code class="min-w-0 flex-1 rounded-md bg-raised p-3 break-all select-all">{{ mine.data.value.address }}</code><UButton color="neutral" variant="outline" icon="i-lucide-copy" @click="copy(mine.data.value.address)">Copy</UButton></div>
      <ol class="list-decimal space-y-1 pl-5">
        <li>Copy this address.</li>
        <li>In the assistant, open the settings for connectors or MCP servers and add a custom one with this address.</li>
        <li>It opens this app. Press Allow.</li>
      </ol>
      <p v-if="mine.data.value && !mine.data.value.address.startsWith('https://')" class="text-quiet">An assistant on the web can only reach this app at a public address with https. An assistant that runs on this computer can use the address above.</p>
    </section>
    <section v-if="mine.data.value?.assistants.length" aria-labelledby="connected">
      <h2 id="connected" class="mb-3 text-base font-semibold">Connected</h2>
      <ul class="panel divide-y divide-line">
        <li v-for="a in mine.data.value.assistants" :key="a.id" class="flex items-center justify-between gap-3 px-4 py-2.5"><span class="min-w-0"><span class="font-medium">{{ a.name }}</span>, {{ a.place }}<span class="block text-quiet">Connected {{ formatMoment(a.connectedAt) }}. {{ a.lastUsedAt ? `Last used ${formatMoment(a.lastUsedAt)}` : 'Never used' }}.</span></span><UButton color="error" variant="ghost" :aria-label="`Disconnect ${a.name}`" @click="disconnect(a.id)">Disconnect</UButton></li>
      </ul>
    </section>
    <section v-if="decided.length" aria-labelledby="decided">
      <h2 id="decided" class="mb-3 text-base font-semibold">Decided</h2>
      <ul class="panel divide-y divide-line">
        <li v-for="s in decided" :id="`s-${s.id}`" :key="s.id" class="px-4 py-2.5"><span class="font-medium">{{ s.title }}</span><span class="block text-quiet">{{ s.status === 'DONE' ? 'Accepted' : 'Refused' }}. {{ s.assistant }}, {{ formatMoment(s.at) }}<template v-if="s.status === 'DONE' && s.record">. <RouterLink :to="placeOf(s)" class="link">Open it</RouterLink></template></span></li>
      </ul>
    </section>
  </div>
</template>
