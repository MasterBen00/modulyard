<script setup lang="ts">
import { ref, watch } from 'vue'
import PhotoButton from '../../core/ui/PhotoButton.vue'
import { shrink } from '../../core/ui/pictures'
import { toast } from '../../core/ui/toast'
import { missing } from './answers'
import type { Question } from './kit'
import { add, newKey } from './phone'

const props = defineProps<{ inspection: string; question: Question; at: number; check: boolean }>()
const number = ref(''), note = ref('')
watch(() => props.question, (q) => {
  number.value = q.number ?? ''
  note.value = q.note ?? ''
}, { immediate: true })
const save = (answer: Question['answer']) => add(props.question.text, props.inspection, { kind: 'ANSWER', answer: { id: props.question.id, answer, number: number.value.trim().replace(',', '.') || null, note: note.value.trim() || null, at: new Date().toISOString() } })
function typed() {
  const value = number.value.trim().replace(',', '.')
  if (value && Number.isNaN(Number(value))) return toast('Enter a number, such as 12.5', true)
  if (value !== (props.question.number ?? '')) void save(null)
}
const noted = () => { if (note.value.trim() !== (props.question.note ?? '')) void save(props.question.answer) }
async function photos(files: File[]) {
  for (const file of files) {
    try {
      await add(`Photo of ${props.question.text}`, props.inspection, { kind: 'PHOTO', photo: { key: newKey(), answerId: props.question.id, at: new Date().toISOString(), content: await shrink(file) } })
    } catch { toast('This picture cannot be read.', true) }
  }
}
const looks = { GOOD: 'border-success bg-success/10 text-success', BAD: 'border-error bg-error/10 text-error', SKIP: 'border-brand bg-brand/10' }
</script>

<template>
  <li class="panel space-y-3 p-4" :class="check && missing(question) && 'border-bad'">
    <p class="font-medium break-words">{{ at }}. {{ question.text }}<span v-if="question.critical" class="font-normal text-quiet"> (important)</span></p>
    <div v-if="question.kind !== 'TEXT'" class="grid gap-2" :class="question.kind === 'CHECK' ? 'grid-cols-3' : 'grid-cols-1'" role="group" :aria-label="question.text">
      <template v-if="question.kind === 'CHECK'"><button v-for="[value, title] in [['GOOD', 'Good'], ['BAD', 'Not good'], ['SKIP', 'Does not apply']] as const" :key="value" type="button" class="min-h-12 rounded-lg border px-1 text-sm font-medium" :class="question.answer === value ? looks[value] : 'border-line'" :aria-pressed="question.answer === value" @click="save(value)">{{ title }}</button></template>
      <div v-else class="flex items-center gap-2"><input v-model="number" class="input min-h-12" inputmode="decimal" :aria-label="question.text" @change="typed" /><span v-if="question.unit" class="shrink-0">{{ question.unit }}</span><span v-if="question.answer" class="shrink-0 text-sm font-medium" :class="question.answer === 'BAD' ? 'text-error' : 'text-success'">{{ question.answer === 'BAD' ? 'Not good' : 'Good' }}</span></div>
      <p v-if="question.kind === 'NUMBER'" class="text-xs text-quiet">Right{{ question.lowest !== null ? ` from ${Number(question.lowest)}` : '' }}{{ question.highest !== null ? ` up to ${Number(question.highest)}` : '' }}</p>
    </div>
    <textarea v-model="note" rows="2" class="input" :aria-label="`Note on ${question.text}`" :placeholder="question.kind === 'TEXT' ? 'Your answer' : 'Note'" @change="noted" />
    <div class="flex flex-wrap items-center gap-3"><PhotoButton :label="question.photo ? 'Add a photo (needed)' : 'Add a photo'" @photos="photos" /><span v-if="question.photos.length" class="text-sm text-quiet">{{ question.photos.length }} {{ question.photos.length === 1 ? 'photo' : 'photos' }}</span></div>
    <p v-if="check && missing(question)" class="text-sm text-bad">{{ missing(question) }}</p>
  </li>
</template>
