<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { call, post, unreachable } from '../../core/api'
import { formatNumber } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { clock, count } from './text'
import type { Answer, Result, Sheet } from './types'

/** Answers are saved on the server while somebody works, and in this browser when the connection is gone. The time is the server's. */
const props = defineProps<{ sheet: Sheet; at: string }>()
const emit = defineEmits<{ finished: [result: Result]; ended: [] }>()
const store = `learning-attempt-${props.sheet.id}`

function kept(): { seq: number; answers: Record<string, Answer> } | null {
  try { return JSON.parse(localStorage.getItem(store) ?? 'null') } catch { return null }
}
const own = kept()
const newer = !!own && own.seq > props.sheet.seq
const answers = ref<Record<string, Answer>>(newer ? own.answers : { ...props.sheet.answers })
let seq = newer ? own.seq : props.sheet.seq
const state = ref<'saved' | 'saving' | 'waiting'>('saved')
const wrong = ref('')
const isAnswered = (a?: Answer) => !!a && (!!a.choices?.length || !!a.text?.trim())
const open = computed(() => props.sheet.questions.filter((q) => !isAnswered(answers.value[q.key])).length)

let timer = 0
let stopped = false
function change(key: string, answer: Answer) {
  answers.value = { ...answers.value, [key]: answer }
  seq++
  // The newest answers survive a closed browser, too.
  try { localStorage.setItem(store, JSON.stringify({ seq, answers: answers.value })) } catch { /* Private windows may not allow it. The server still has them. */ }
  state.value = 'saving'
  clearTimeout(timer)
  timer = window.setTimeout(save, 700)
}
function choose(key: string, kind: string, choice: string, on: boolean) {
  const now = answers.value[key]?.choices ?? []
  change(key, { choices: kind === 'ONE' ? [choice] : on ? [...now, choice] : now.filter((c) => c !== choice) })
}
async function save() {
  const mine = seq
  try {
    const r = await call<{ open: boolean; seq: number; secondsLeft: number | null }>('PUT', `${props.at}/answers`, { answers: answers.value, seq: mine }, { patience: 15 })
    if (stopped) return
    if (!r.open) return over()
    left(r.secondsLeft)
    wrong.value = ''
    if (mine === seq) state.value = 'saved'
  } catch (error) {
    if (stopped) return
    state.value = 'waiting'
    if (unreachable(error)) { clearTimeout(timer); timer = window.setTimeout(save, 4000) }
    else wrong.value = (error as Error).message
  }
}
function over() { stopped = true; forget(); emit('ended') }
const forget = () => { try { localStorage.removeItem(store) } catch { /* See above. */ } }

const ends = ref<number | null>(null)
const now = ref(performance.now())
const left = (seconds: number | null) => { ends.value = seconds === null ? null : performance.now() + seconds * 1000 }
left(props.sheet.secondsLeft)
const seconds = computed(() => (ends.value === null ? null : Math.max(0, (ends.value - now.value) / 1000)))
const soon = computed(() => seconds.value !== null && seconds.value <= 60)

const asking = ref(false)
const form = useForm()
async function submit() {
  clearTimeout(timer)
  const worked = await form.submit(async () => {
    const r = await post<Result>(`${props.at}/submit`, { answers: answers.value, seq })
    stopped = true
    forget()
    emit('finished', r)
  })
  if (!worked) { asking.value = false; timer = window.setTimeout(save, 4000) }
}
let ticking = 0
let lastTry = 0
function tick() {
  now.value = performance.now()
  // Without a connection it tries again. What was saved in time counts anyway.
  if (seconds.value === 0 && !stopped && !form.busy.value && now.value - lastTry > 4000) { lastTry = now.value; void submit() }
}
const warn = (event: BeforeUnloadEvent) => { if (state.value !== 'saved' && !stopped) event.preventDefault() }
onMounted(() => { ticking = window.setInterval(tick, 500); addEventListener('beforeunload', warn); if (newer) { state.value = 'saving'; void save() } })
onBeforeUnmount(() => { if (!stopped && state.value === 'saving') void save(); stopped = true; clearInterval(ticking); clearTimeout(timer); removeEventListener('beforeunload', warn) })
</script>

<template>
  <form class="panel" novalidate @submit.prevent="asking = true">
    <header class="sticky top-0 z-10 flex flex-wrap items-center justify-between gap-x-4 gap-y-1 rounded-t-[inherit] border-b border-line bg-panel px-5 py-3 sm:px-7">
      <h2 class="min-w-0 font-semibold break-words">{{ sheet.quiz }}</h2>
      <div class="flex items-center gap-4 text-sm">
        <span role="status" :class="state === 'waiting' ? 'text-warning' : 'text-quiet'">{{ state === 'saved' ? 'Answers saved' : state === 'saving' ? 'Saving' : 'Not saved yet, trying again' }}</span>
        <span v-if="seconds !== null" class="flex items-center gap-1.5 font-medium tabular-nums" :class="soon && 'text-bad'"><UIcon name="i-lucide-timer" class="size-4" /><span class="sr-only">Time left: </span>{{ clock(seconds) }}</span>
      </div>
    </header>
    <p class="sr-only" role="alert">{{ soon ? 'Less than one minute left' : '' }}</p>
    <div class="space-y-8 p-5 sm:p-7">
      <p v-if="wrong" role="alert" class="text-sm text-bad">{{ wrong }}</p>
      <fieldset v-for="(q, i) in sheet.questions" :key="q.key" class="min-w-0">
        <legend class="mb-3 w-full"><span class="flex items-baseline justify-between gap-3 text-sm text-quiet"><span>Question {{ i + 1 }} of {{ sheet.questions.length }}</span><span class="shrink-0">{{ formatNumber(q.points) }} {{ Number(q.points) === 1 ? 'point' : 'points' }}</span></span><span class="block font-medium break-words">{{ q.text }}</span><span v-if="q.kind === 'MANY'" class="block text-sm text-quiet">Choose all that are right.</span></legend>
        <div v-if="q.choices.length" class="space-y-2">
          <label v-for="c in q.choices" :key="c.key" class="flex min-h-11 cursor-pointer items-start gap-3 rounded-lg border border-line px-3 py-2.5 hover:bg-raised has-checked:border-brand has-checked:bg-raised"><input :type="q.kind === 'ONE' ? 'radio' : 'checkbox'" :name="q.key" class="mt-1" :checked="answers[q.key]?.choices?.includes(c.key)" @change="choose(q.key, q.kind, c.key, ($event.target as HTMLInputElement).checked)" /><span class="min-w-0 break-words">{{ c.text }}</span></label>
        </div>
        <input v-else-if="q.kind === 'SHORT'" class="input max-w-md" maxlength="500" autocomplete="off" :aria-label="`Answer to question ${i + 1}`" :value="answers[q.key]?.text ?? ''" @input="change(q.key, { text: ($event.target as HTMLInputElement).value })" />
        <textarea v-else class="input min-h-32" maxlength="10000" :aria-label="`Answer to question ${i + 1}`" :value="answers[q.key]?.text ?? ''" @input="change(q.key, { text: ($event.target as HTMLTextAreaElement).value })" />
      </fieldset>
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Submit answers</UButton>
    </div>
  </form>
  <ModalDialog v-if="asking" title="Submit your answers?" @close="asking = false">
    <p class="text-sm">{{ open ? `${count(open, 'question')} ${open === 1 ? 'has' : 'have'} no answer yet.` : 'You have answered every question.' }} You cannot change anything after this.</p>
    <div class="mt-4 flex flex-wrap gap-2"><UButton :loading="form.busy.value" @click="submit">Submit</UButton><UButton color="neutral" variant="outline" @click="asking = false">Go back</UButton></div>
  </ModalDialog>
</template>
