<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { post } from '../../core/api'
import { formatDate } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { FEELINGS, another, blockOf, clock, freeBlock, plain, setText, setsOf, type Block, type Choice, type Session } from './kit'

/** Writes down one workout, set by set, with a clock for the rest. It is kept on this device until it is saved, so a closed page loses nothing. */
const props = defineProps<{ path: string; keep: string; session: Session | null; exercises: Choice[]; unit: string; today: string; photos?: string }>()
const emit = defineEmits<{ day: [day: string]; saved: [result: { id: string; bests: string | null; goals: string[] }] }>()

interface Draft { day: string | null; date: string; minutes: string; feeling: string; text: string; request: string; began: number; blocks: Block[] }
const place = computed(() => `gym-workout:${props.keep}`)
const fresh = (): Draft => ({ day: props.session?.day ?? null, date: props.today, minutes: '', feeling: '', text: '', request: crypto.randomUUID(), began: Date.now(), blocks: props.session?.tasks.map(blockOf) ?? [] })
function kept(): Draft | null {
  try {
    const d = JSON.parse(localStorage.getItem(place.value) ?? 'null') as Draft | null
    return d && Array.isArray(d.blocks) && Date.now() - d.began < 12 * 3600_000 ? d : null
  } catch { return null }
}
const began = kept()
const d = ref<Draft>(began ?? fresh())
const touched = ref(!!began)
watch(() => props.session?.day, (day) => { if (day !== d.value.day && !touched.value) d.value = fresh() })
watch(d, () => { if (touched.value) try { localStorage.setItem(place.value, JSON.stringify(d.value)) } catch { /* a full or closed store only means that nothing is kept */ } }, { deep: true })
function start(day: string) { if (day === d.value.day) return; touched.value = false; try { localStorage.removeItem(place.value) } catch { /* nothing was kept */ } emit('day', day) }

const rest = ref(0)
const over = ref(false)
let until = 0
let timer = 0
function pause(seconds: number) {
  until = Date.now() + seconds * 1000
  over.value = false
  rest.value = seconds
  clearInterval(timer)
  timer = window.setInterval(() => {
    rest.value = Math.max(0, Math.ceil((until - Date.now()) / 1000))
    if (!rest.value) { clearInterval(timer); over.value = true; navigator.vibrate?.(300) }
  }, 250)
}
function stop() { clearInterval(timer); rest.value = 0; over.value = false }
onBeforeUnmount(() => clearInterval(timer))
/** Ticking a set fills in what the plan says and starts the clock. */
function done(b: Block, i: number) {
  const r = b.rows[i]!
  touched.value = true
  if (!r.done) return
  if ((b.kind === 'WEIGHT' || b.kind === 'BODY') && !r.reps) r.reps = b.task?.reps?.match(/\d+/g)?.at(-1) ?? ''
  if (b.task?.rest && i < b.rows.length - 1) pause(b.task.rest)
}
const extra = ref('')
function add() { const c = props.exercises.find((e) => e.id === extra.value); if (c) { touched.value = true; d.value.blocks.push(freeBlock(c)) } extra.value = '' }

const problem = ref('')
const form = useForm()
async function save() {
  const found = setsOf(d.value.blocks)
  problem.value = 'problem' in found ? found.problem : ''
  if ('problem' in found) return
  const minutes = d.value.minutes.trim()
  if (minutes && !/^\d{1,4}$/.test(minutes)) { problem.value = 'Write the minutes as a number.'; return }
  let result: { id: string; bests: string | null; goals: string[] } | undefined
  if (!(await form.submit(async () => { result = await post(props.path, { request: d.value.request, day: d.value.day, date: d.value.date, minutes: minutes ? Number(minutes) : null, feeling: d.value.feeling ? Number(d.value.feeling) : null, text: d.value.text.trim() || null, sets: found.sets }) }))) return
  stop()
  try { localStorage.removeItem(place.value) } catch { /* nothing was kept */ }
  touched.value = false
  d.value = fresh()
  emit('saved', result!)
}
</script>

<template>
  <form class="space-y-4 text-sm" novalidate @submit.prevent="save" @input="touched = true">
    <div v-if="session && session.days.length > 1" class="flex flex-wrap items-center gap-2" role="group" aria-label="Day of the plan">
      <button v-for="x in session.days" :key="x" type="button" class="min-h-10 rounded-md border px-4 font-medium" :class="x === d.day ? 'border-brand bg-brand/10 text-brand' : 'border-line hover:border-brand'" :aria-pressed="x === d.day" @click="start(x)">{{ x }}<span v-if="x === session.next" class="ml-1 text-xs font-normal">next</span></button>
    </div>
    <section v-for="(b, k) in d.blocks" :key="`${b.exercise}-${k}`" class="panel p-4" :aria-label="b.name">
      <div class="flex items-start gap-3">
        <img v-if="b.task?.photo" :src="photos ? `${photos}/${b.exercise}` : `/api/files/${b.task.photo}`" alt="" class="size-14 shrink-0 rounded-md object-cover" onerror="this.remove()">
        <div class="min-w-0 flex-1"><h3 class="font-semibold">{{ b.name }}</h3>
          <p v-if="b.task" class="text-quiet">{{ [`${b.task.sets} x ${b.task.reps ?? '?'}`, b.task.rest ? `${b.task.rest} s rest` : '', b.task.note ?? ''].filter(Boolean).join(', ') }}</p>
          <p v-if="b.task?.last.length" class="text-xs text-quiet">{{ formatDate(b.task.lastOn!) }}: {{ b.task.last.map((s) => setText(s, unit)).join(', ') }}</p>
          <p v-if="b.task?.why" class="mt-1 flex items-start gap-1 text-xs text-success"><UIcon name="i-lucide-trending-up" class="mt-px size-3.5 shrink-0" />{{ b.task.why }}</p></div>
        <UButton v-if="!b.task" type="button" color="neutral" variant="ghost" icon="i-lucide-x" :aria-label="`Remove ${b.name}`" @click="d.blocks.splice(k, 1)" />
      </div>
      <details v-if="b.task && (b.task.about || b.task.video || b.task.instead || b.task.mistakes)" class="mt-2 text-xs"><summary class="cursor-pointer text-brand">How to do it</summary><div class="mt-1 space-y-1"><p v-if="b.task.about" class="whitespace-pre-line">{{ b.task.about }}</p><p v-if="b.task.mistakes" class="whitespace-pre-line">Take care: {{ b.task.mistakes }}</p><p v-if="b.task.instead">If it is taken: {{ b.task.instead }}</p><a v-if="b.task.video" :href="b.task.video" target="_blank" rel="noopener noreferrer" class="link">Watch a video</a></div></details>
      <ol class="mt-3 space-y-2">
        <li v-for="(r, i) in b.rows" :key="i" class="flex items-center gap-2" :class="r.done && 'opacity-70'">
          <span class="w-5 shrink-0 text-center text-xs text-quiet">{{ r.warmUp ? 'W' : i + 1 }}</span>
          <template v-if="b.kind === 'WEIGHT' || b.kind === 'BODY'"><input v-if="b.kind === 'WEIGHT'" v-model="r.weight" class="input min-w-0 flex-1 text-center" inputmode="decimal" :placeholder="unit" :aria-label="`${b.name}, set ${i + 1}, weight in ${unit}`"><input v-model="r.reps" class="input min-w-0 flex-1 text-center" inputmode="numeric" :placeholder="b.task?.reps ?? 'times'" :aria-label="`${b.name}, set ${i + 1}, repetitions`"></template>
          <template v-else><input v-if="b.kind === 'DISTANCE'" v-model="r.distance" class="input min-w-0 flex-1 text-center" inputmode="decimal" placeholder="km" :aria-label="`${b.name}, set ${i + 1}, kilometres`"><input v-model="r.seconds" class="input min-w-0 flex-1 text-center" :placeholder="b.kind === 'TIME' ? (b.task?.reps ?? 'seconds') : 'min:sec'" :aria-label="`${b.name}, set ${i + 1}, time`"></template>
          <label class="grid size-10 shrink-0 cursor-pointer place-items-center rounded-md border has-focus-visible:outline-2" :class="r.done ? 'border-success bg-success/15 text-success' : 'border-line text-quiet'"><input v-model="r.done" type="checkbox" class="sr-only" :aria-label="`${b.name}, set ${i + 1} is done`" @change="done(b, i)"><UIcon name="i-lucide-check" class="size-5" /></label>
          <UButton type="button" color="neutral" variant="ghost" size="sm" icon="i-lucide-x" :aria-label="`Remove set ${i + 1} of ${b.name}`" :disabled="b.rows.length === 1" @click="b.rows.splice(i, 1); touched = true" />
        </li>
      </ol>
      <div class="mt-2 flex flex-wrap gap-2"><UButton type="button" size="sm" color="neutral" variant="ghost" icon="i-lucide-plus" @click="b.rows.push(another(b)); touched = true">Set</UButton><UButton v-if="b.kind === 'WEIGHT' && !b.rows.some((r) => r.warmUp)" type="button" size="sm" color="neutral" variant="ghost" icon="i-lucide-flame" @click="b.rows.unshift({ ...another(b), weight: plain(Math.round(Number(b.rows[0]?.weight || 0) / 2)) === '0' ? '' : plain(Math.round(Number(b.rows[0]?.weight || 0) / 2)), reps: '10', warmUp: true }); touched = true">Warm-up</UButton></div>
    </section>
    <div class="flex gap-2"><select v-model="extra" class="input min-w-0 flex-1" aria-label="Another exercise" @change="add"><option value="">{{ d.blocks.length ? 'Add another exercise' : 'Choose an exercise' }}</option><option v-for="e in exercises" :key="e.id" :value="e.id">{{ e.name }}</option></select></div>
    <section class="panel space-y-4 p-4" aria-label="At the end">
      <fieldset><legend class="mb-1.5 font-medium">How did it feel?</legend><div class="flex flex-wrap gap-2"><label v-for="[f, title] in FEELINGS" :key="f" class="cursor-pointer rounded-md border border-line px-3 py-2 has-checked:border-brand has-checked:bg-brand/10 has-focus-visible:outline-2"><input v-model="d.feeling" type="radio" class="sr-only" :value="f">{{ title }}</label></div></fieldset>
      <div class="grid grid-cols-2 gap-4"><TextField v-model="d.minutes" label="Minutes" inputmode="numeric" :error="form.fields.value.minutes" /><TextField v-model="d.date" label="Day" type="date" :max="today" :error="form.fields.value.date" /></div>
      <FormField v-slot="x" label="A word to the trainer"><textarea :id="x.id" v-model="d.text" class="input min-h-16" maxlength="2000" /></FormField>
      <p v-if="problem || form.problem.value" role="alert" class="text-bad">{{ problem || form.problem.value }}</p>
      <UButton type="submit" size="lg" block :loading="form.busy.value">Save the workout</UButton>
    </section>
    <div v-if="rest || over" class="sticky bottom-3 z-10 flex items-center justify-between gap-3 rounded-lg border border-brand bg-panel px-4 py-3 shadow-lg" role="timer"><span class="flex items-center gap-2"><UIcon name="i-lucide-timer" class="size-5 text-brand" /><span v-if="over" class="font-semibold">Go on with the next set</span><span v-else>Rest <strong class="text-lg tabular-nums">{{ clock(rest) }}</strong></span></span><span class="flex gap-1"><UButton v-if="rest" type="button" size="sm" color="neutral" variant="outline" @click="pause(rest + 30)">+30 s</UButton><UButton type="button" size="sm" color="neutral" variant="ghost" @click="stop">{{ over ? 'OK' : 'Skip' }}</UButton></span></div>
  </form>
</template>
