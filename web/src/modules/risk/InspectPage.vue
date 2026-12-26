<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { formatDate } from '../../core/format'
import { me } from '../../core/session'
import { missing } from './answers'
import QuestionCard from './QuestionCard.vue'
import { add, again, closePage, forget, inspections, keepPage, loadProblem, online, openPage, phase, readyOffline, refresh, refused, signedOut, today, waiting } from './phone'

/** Inspections on a phone. It opens and works without a connection. */
const failed = ref('')
onMounted(async () => {
  document.title = 'My inspections'
  try { await openPage() } catch { failed.value = 'This browser cannot keep answers on this phone. Use a normal window, not a private one.' }
})
onBeforeUnmount(closePage)
watch(phase, (p) => { if (p === 'ready') void keepPage() })

const picked = ref('')
const current = computed(() => inspections.value?.find((i) => i.id === picked.value))
const check = ref(false)
const left = computed(() => current.value?.questions.filter((q) => missing(q)).length ?? 0)
function pick(id: string) {
  picked.value = id
  check.value = false
  scrollTo(0, 0)
}
async function finish() {
  if (left.value) {
    check.value = true
    document.querySelector('li.border-bad')?.scrollIntoView({ block: 'center' })
    return
  }
  await add(`Finish ${current.value!.name}`, current.value!.id, { kind: 'FINISH', note: null })
  pick('')
}
const status = computed(() => (signedOut.value ? 'Sign in again' : online.value ? (waiting.value ? 'Sending' : 'Up to date') : 'No connection'))
</script>

<template>
  <div class="mx-auto flex min-h-dvh w-full max-w-xl flex-col">
    <header class="sticky top-0 z-10 flex items-center justify-between gap-3 border-b border-line bg-panel px-4 py-2.5">
      <div class="flex min-w-0 items-center gap-2"><UButton v-if="current" color="neutral" variant="ghost" icon="i-lucide-arrow-left" class="min-h-11" aria-label="Back to the list" @click="pick('')" /><UButton v-else to="/" color="neutral" variant="ghost" icon="i-lucide-house" class="min-h-11" aria-label="Home" /><div class="min-w-0"><h1 class="truncate font-semibold">{{ current?.name ?? 'My inspections' }}</h1><p class="truncate text-xs text-quiet">{{ current ? [current.number, current.place].filter(Boolean).join(', ') : me?.name }}</p></div></div>
      <button type="button" class="flex min-h-11 shrink-0 items-center gap-1.5 rounded-lg px-2 text-sm" :class="online && !signedOut ? 'text-quiet' : 'font-medium text-warning'" @click="refresh()"><UIcon :name="online ? 'i-lucide-cloud-check' : 'i-lucide-cloud-off'" class="size-5" />{{ status }}<span v-if="waiting"> ({{ waiting }})</span></button>
    </header>
    <main class="flex-1 space-y-4 p-4 pb-28">
      <p v-if="failed" role="alert" class="panel p-5 text-bad">{{ failed }}</p>
      <div v-else-if="phase === 'other'" class="panel p-6"><h2 class="font-semibold">This is open in another tab</h2><p class="mt-1 text-sm text-quiet">Close it there, then load this page again.</p></div>
      <USkeleton v-else-if="phase === 'loading' && !inspections" class="h-80 rounded-xl" aria-label="Loading" />
      <p v-else-if="!inspections" role="alert" class="panel p-5 text-sm">{{ loadProblem || 'There is no connection, and your inspections are not on this phone yet.' }}</p>
      <template v-else>
        <p v-if="signedOut" class="panel p-4 text-sm">You are signed out. Everything you do is kept on this phone. <a class="link" href="/sign-in?next=/inspect">Sign in</a> to send it.</p>
        <section v-if="refused.length" class="panel border-bad/50 p-4" aria-label="Not accepted">
          <h2 class="font-semibold text-bad">This was not accepted</h2>
          <ul class="mt-2 divide-y divide-line text-sm"><li v-for="u in refused" :key="u.at" class="py-3"><p class="font-medium break-words">{{ u.title }}</p><p class="text-quiet">{{ u.problem }}</p><div class="mt-2 flex gap-2"><UButton color="neutral" variant="outline" class="min-h-11" @click="again(u)">Send again</UButton><UButton color="error" variant="ghost" class="min-h-11" @click="forget(u)">Remove</UButton></div></li></ul>
        </section>
        <template v-if="current">
          <p v-if="current.instructions" class="panel p-4 text-sm whitespace-pre-line">{{ current.instructions }}</p>
          <ol class="space-y-3"><template v-for="(q, i) in current.questions" :key="q.id"><li v-if="q.section && q.section !== current.questions[i - 1]?.section" class="pt-2 font-semibold">{{ q.section }}</li><QuestionCard :inspection="current.id" :question="q" :at="i + 1" :check /></template></ol>
        </template>
        <template v-else>
          <div v-if="!inspections.length" class="panel p-8 text-center"><UIcon name="i-lucide-clipboard-check" class="size-8 text-quiet" /><h2 class="mt-2 font-semibold">Nothing to inspect</h2><p class="mt-1 text-sm text-quiet">New inspections for you show up here.</p></div>
          <ul v-else class="space-y-3"><li v-for="i in inspections" :key="i.id"><button type="button" class="panel flex w-full items-center justify-between gap-3 p-4 text-left" @click="pick(i.id)"><span class="min-w-0"><span class="block font-medium break-words">{{ i.name }}</span><span class="block text-sm" :class="i.dueOn < today ? 'text-bad' : 'text-quiet'">{{ i.dueOn < today ? 'Was due' : 'On' }} {{ formatDate(i.dueOn) }}{{ i.place ? `, ${i.place}` : '' }}</span></span><span class="shrink-0 text-sm text-quiet tabular-nums">{{ i.questions.filter((q) => !missing(q)).length }} of {{ i.questions.length }}</span></button></li></ul>
          <p class="text-center text-xs text-quiet">{{ readyOffline ? 'This page also opens without a connection.' : 'Keep this page open while you have no connection.' }}</p>
        </template>
      </template>
    </main>
    <footer v-if="current" class="fixed inset-x-0 bottom-0 z-10 border-t border-line bg-panel p-3"><div class="mx-auto max-w-xl"><UButton size="xl" block class="min-h-13" :color="left ? 'neutral' : 'primary'" :variant="left ? 'outline' : 'solid'" icon="i-lucide-check" @click="finish">{{ left ? `${left} still open` : 'Finish' }}</UButton></div></footer>
  </div>
</template>
