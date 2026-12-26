<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'
import { get, post, Problem } from '../../core/api'
import { formatDate, formatMoment } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt, toast } from '../../core/ui/toast'
import CodeBox from './CodeBox.vue'
import { codeIn, useRefresh, type Audit, type AuditLine } from './kit'

const route = useRoute()
const client = useQueryClient()
const refresh = useRefresh()
const path = computed(() => `/api/assets/audits/${route.params.id}`)
const key = computed(() => ['side', 'assets.audit', route.params.id, 'page'])
const { data, error } = useQuery({ queryKey: key, queryFn: () => get<Audit>(path.value) })
const said = ref<{ text: string; bad: boolean } | null>(null)
const busy = ref(false)
const ask = ref<'' | 'finish' | 'correct'>('')
const words = { WAITING: 'Not seen yet', FOUND: 'Found', MISSING: 'Missing', UNEXPECTED: 'Unexpected' }
const order = ['UNEXPECTED', 'MISSING', 'WAITING', 'FOUND'] as const
const groups = computed(() => order.map((result) => ({ result, lines: (data.value?.lines ?? []).filter((l) => l.result === result) })).filter((g) => g.lines.length))

// Scans can come faster than answers, so they wait for each other.
let queue = Promise.resolve()
const scan = (text: string) => (queue = queue.then(() => mark({ code: codeIn(text) })))
async function mark(body: { code?: string; assetId?: string; found?: boolean }) {
  try {
    const { marked, audit } = await post<{ marked: string; audit: Audit }>(`${path.value}/found`, body)
    client.setQueryData(key.value, audit)
    const line = audit.lines.find((l) => l.assetId === marked)
    if (body.code) say(line ? `${line.name}: ${line.result === 'UNEXPECTED' ? 'found, but it should be somewhere else' : 'found'}` : 'Found', false)
  } catch (e) {
    say((e instanceof Problem && Object.values(e.fields)[0]) || (e as Error).message, true)
  }
}
function say(text: string, bad: boolean) {
  said.value = { text, bad }
  navigator.vibrate?.(bad ? [80, 60, 80] : 40)
}
const tick = (line: AuditLine) => mark({ assetId: line.assetId, found: line.result === 'WAITING' })
async function go(action: 'finish' | 'correct') {
  busy.value = true
  const ok = await attempt(async () => {
    const answer = await post<{ changed: number } | undefined>(`${path.value}/${action}`)
    toast(action === 'finish' ? 'Finished' : `${answer!.changed} corrected`)
  })
  if (ok) await refresh()
  busy.value = false
  ask.value = ''
}
</script>

<template>
  <div class="mx-auto max-w-3xl">
    <PageHeader :title="data?.name ?? 'Audit'" :note="data && !data.name.startsWith(data.place) ? `${data.place}, ${formatDate(data.date)}` : undefined" :back="{ to: `/r/assets.audit/${route.params.id}`, title: 'Audit' }">
      <UButton v-if="data?.state === 'OPEN' && data.canCount" @click="ask = 'finish'">Finish</UButton>
      <UButton v-if="data?.state === 'DONE' && data.toCorrect && data.canCorrect" icon="i-lucide-wand-sparkles" @click="ask = 'correct'">Correct {{ data.toCorrect }}</UButton>
    </PageHeader>
    <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
    <template v-if="data">
      <div v-if="data.state === 'OPEN' && data.canCount" class="panel mb-4 space-y-3 p-4">
        <CodeBox button="Found it" @code="scan" />
        <p v-if="said" aria-live="polite" class="text-base font-medium break-words" :class="said.bad && 'text-bad'">{{ said.text }}</p>
      </div>
      <dl class="panel mb-4 grid grid-cols-3 divide-x divide-line text-center text-sm">
        <div class="p-3"><dt class="text-quiet">Found</dt><dd class="text-lg font-semibold tabular-nums">{{ data.found }} of {{ data.expected }}</dd></div>
        <div class="p-3"><dt class="text-quiet">{{ data.state === 'OPEN' ? 'Not seen yet' : 'Missing' }}</dt><dd class="text-lg font-semibold tabular-nums">{{ data.state === 'OPEN' ? data.expected - data.found : data.missing }}</dd></div>
        <div class="p-3"><dt class="text-quiet">Unexpected</dt><dd class="text-lg font-semibold tabular-nums">{{ data.unexpected }}</dd></div>
      </dl>
      <section v-for="g in groups" :key="g.result" class="panel mb-4" :aria-label="words[g.result]">
        <h2 class="border-b border-line px-4 py-3 text-sm font-semibold">{{ words[g.result] }}</h2>
        <ul class="divide-y divide-line">
          <li v-for="l in g.lines" :key="l.assetId" class="flex items-center gap-3 px-4 py-3 text-sm">
            <input v-if="data.state === 'OPEN' && data.canCount" type="checkbox" class="size-5 shrink-0 accent-brand" :checked="l.result !== 'WAITING'" :aria-label="`${l.name} is here`" @change="tick(l)" />
            <span class="min-w-0 flex-1"><RouterLink :to="`/r/assets.asset/${l.assetId}`" class="link break-words">{{ l.name }}</RouterLink><span class="block text-quiet break-words">{{ [l.number, l.serial, l.holder && `with ${l.holder}`].filter(Boolean).join(', ') }}</span><span v-if="l.result === 'UNEXPECTED' && l.registeredAt" class="block text-quiet">The register says {{ l.registeredAt }}</span></span>
            <span class="shrink-0 text-right text-quiet"><template v-if="l.corrected">Corrected</template><template v-else-if="l.foundAt"><span class="hidden sm:inline">{{ formatMoment(l.foundAt) }}</span></template></span>
          </li>
        </ul>
      </section>
      <p v-if="!data.lines.length" class="panel p-4 text-sm text-quiet">The register has nothing at this place. Scan what you find here.</p>
    </template>
    <ModalDialog v-if="ask && data" :title="ask === 'finish' ? 'Finish the audit?' : 'Correct the register?'" @close="ask = ''">
      <p class="mb-4 text-sm">{{ ask === 'finish' ? `${data.expected - data.found} were not seen and count as missing. After this nothing can be ticked any more.` : 'What was found here gets this place. What is missing loses its place and is marked as not found. Assets that someone handed over since then stay as they are.' }}</p>
      <UButton :loading="busy" @click="go(ask)">{{ ask === 'finish' ? 'Finish' : 'Correct' }}</UButton>
    </ModalDialog>
  </div>
</template>
