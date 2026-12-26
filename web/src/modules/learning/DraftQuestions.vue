<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref } from 'vue'
import { get, post } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

/** The AI helper drafts questions from the words of a course. The trainer corrects them, and only those with a tick are added. */
const props = defineProps<{ bank: string }>()
const emit = defineEmits<{ close: [] }>()
interface Draft { kind: string; name: string; choices: { choice: string; correct: boolean }[]; explanation: string | null; use: boolean }
const client = useQueryClient()
const form = reactive({ course: null as string | null, lesson: '', count: 5 })
const lessons = useQuery({ queryKey: computed(() => ['learning', 'question-drafts', form.course]), queryFn: () => get<{ key: string; title: string }[]>(`/api/m/learning/question-drafts/${form.course}`), enabled: computed(() => !!form.course), retry: false })
const drafts = ref<Draft[]>([])
const { busy, problem, fields, submit } = useForm()
const chosen = computed(() => drafts.value.filter((d) => d.use))
const draft = () => submit(async () => {
  drafts.value = (await post<Omit<Draft, 'use'>[]>(`/api/m/learning/question-drafts/${form.course}`, { lesson: form.lesson || null, count: Number(form.count) })).map((d) => ({ ...d, use: false }))
})
async function add() {
  let added = 0
  const done = await submit(async () => {
    for (const d of chosen.value) {
      const right = d.choices.filter((c) => c.correct).length
      await post('/api/records/learning.question', { bankId: props.bank, kind: right > 1 ? 'MANY' : 'ONE', name: d.name, points: 1, explanation: d.explanation, choices: d.choices.filter((c) => c.choice.trim()) })
      // What is in the bank already must not be added again when the next one has a problem.
      drafts.value = drafts.value.filter((x) => x !== d)
      added++
    }
  })
  if (added) toast(added === 1 ? 'One question added' : `${added} questions added`)
  if (done) emit('close')
  if (added) await client.invalidateQueries({ queryKey: ['list', 'learning.question'] })
}
</script>

<template>
  <ModalDialog title="Draft questions from a course" wide @close="emit('close')">
    <p v-if="problem && !Object.keys(fields).length" role="alert" class="mb-4 text-sm text-bad">{{ problem }}</p>
    <form v-if="!drafts.length" class="space-y-4" novalidate @submit.prevent="draft">
      <p class="text-sm text-quiet">The words of the lessons, and what is said in videos with captions, are sent to the AI service of your company.</p>
      <FormField v-slot="f" label="Course"><LinkInput :id="f.id" v-model="form.course" link-to="learning.course" name="Course" @update:model-value="form.lesson = ''" /></FormField>
      <p v-if="lessons.data.value && !lessons.data.value.length" class="text-sm text-bad">This course has no text to ask about.</p>
      <div v-if="lessons.data.value?.length" class="grid gap-4 sm:grid-cols-2">
        <FormField v-slot="f" label="From"><select :id="f.id" v-model="form.lesson" class="input"><option value="">All lessons</option><option v-for="l in lessons.data.value" :key="l.key" :value="l.key">{{ l.title }}</option></select></FormField>
        <FormField v-slot="f" label="How many" :error="fields.count"><input :id="f.id" v-model="form.count" type="number" min="1" max="20" class="input" :aria-describedby="f.describedby" /></FormField>
      </div>
      <UButton type="submit" icon="i-lucide-sparkles" :loading="busy" :disabled="!lessons.data.value?.length">{{ busy ? 'Writing, this can take a minute' : 'Write drafts' }}</UButton>
    </form>
    <form v-else class="space-y-4" novalidate @submit.prevent="add">
      <p class="text-sm">Read each one. An AI can be wrong. Correct what is not right, and tick the ones you want.</p>
      <fieldset v-for="(d, i) in drafts" :key="i" class="rounded-lg border p-4 text-sm" :class="d.use ? 'border-brand' : 'border-line'">
        <legend class="sr-only">Question {{ i + 1 }}</legend>
        <label class="flex items-center gap-3 font-medium"><input v-model="d.use" type="checkbox" class="size-4 accent-brand" />Add question {{ i + 1 }}</label>
        <textarea v-model="d.name" class="input mt-3 min-h-16" maxlength="500" :aria-label="`Question ${i + 1}`" />
        <ul class="mt-2 space-y-2"><li v-for="(c, n) in d.choices" :key="n" class="flex items-center gap-3"><input v-model="c.correct" type="checkbox" class="size-4 accent-brand" :aria-label="`Choice ${n + 1} of question ${i + 1} is right`" /><input v-model="c.choice" class="input" maxlength="300" :aria-label="`Choice ${n + 1} of question ${i + 1}`" /></li></ul>
        <label class="mt-3 block text-quiet">Explanation<textarea v-model="d.explanation" class="input mt-1 min-h-16 text-ink" maxlength="1000" /></label>
      </fieldset>
      <div class="flex flex-wrap gap-2"><UButton type="submit" :loading="busy" :disabled="!chosen.length">{{ chosen.length === 1 ? 'Add one question' : `Add ${chosen.length} questions` }}</UButton><UButton color="neutral" variant="ghost" @click="drafts = []">Start again</UButton></div>
    </form>
  </ModalDialog>
</template>
