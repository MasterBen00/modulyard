<script setup lang="ts">
import { ref } from 'vue'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import BlocksEditor from './BlocksEditor.vue'
import LessonBlocks from './LessonBlocks.vue'
import PackageField from './PackageField.vue'
import { kinds, type Block, type Lesson } from './types'

/** Changes the lesson it is given; the page around it saves. @prop names what files are called, by id */
const props = defineProps<{ lesson: Lesson; course: string; canEdit: boolean; names: Record<string, string>; banks: Record<string, string>; sections: string[]; section: number }>()
const emit = defineEmits<{ remove: []; section: [to: number]; more: [{ title: string; block: Block }[]] }>()
const l = props.lesson
const look = ref(!props.canEdit)
const FILES = '/api/m/learning/files/'
const about = { PAGE: 'What people read and watch', QUIZ: 'Words above the quiz', ASSIGNMENT: 'What people have to do', SESSION: 'What the session is about', PRACTICE: 'What people have to show', PACKAGE: 'Words above the course' }
</script>

<template>
  <section class="panel min-w-0 space-y-5 p-5 sm:p-6" aria-label="Lesson">
    <div class="flex flex-wrap items-center justify-between gap-2">
      <h2 class="flex items-center gap-2 font-semibold"><UIcon :name="kinds[l.kind].icon" class="size-4 text-quiet" />{{ kinds[l.kind].title }}</h2>
      <div class="flex gap-1"><UButton size="sm" color="neutral" :variant="look ? 'soft' : 'ghost'" icon="i-lucide-eye" :aria-pressed="look" @click="look = !look">Preview</UButton><UButton v-if="canEdit" size="sm" color="neutral" variant="ghost" icon="i-lucide-trash-2" @click="emit('remove')">Remove</UButton></div>
    </div>
    <template v-if="look">
      <h3 class="text-xl font-semibold tracking-tight break-words">{{ l.title }}</h3>
      <LessonBlocks :blocks="l.blocks" :at="FILES" />
      <p v-if="!l.blocks.length" class="text-sm text-quiet">There is no text yet.</p>
    </template>
    <div v-else class="space-y-5" :inert="!canEdit">
      <FormField v-slot="x" label="Title" required><input :id="x.id" v-model="l.title" class="input" maxlength="200" /></FormField>
      <div class="grid gap-4 sm:grid-cols-2">
        <FormField v-slot="x" label="Minutes it takes, about"><input :id="x.id" v-model.number="l.minutes" type="number" min="1" max="6000" class="input" /></FormField>
        <FormField v-slot="x" label="Section"><select :id="x.id" class="input" :value="section" @change="emit('section', Number(($event.target as HTMLSelectElement).value))"><option v-for="(s, i) in sections" :key="i" :value="i">{{ s }}</option></select></FormField>
      </div>
      <label class="flex cursor-pointer items-center gap-3 text-sm"><input v-model="l.required" type="checkbox" />Required to finish the course</label>

      <fieldset v-if="l.quiz" class="space-y-4 border-t border-line pt-5">
        <legend class="sr-only">Quiz</legend>
        <div>
          <h3 class="text-sm font-semibold">Questions</h3>
          <p class="mb-3 text-sm text-quiet">With a number, each attempt gets that many, picked by chance. Empty means all of them.</p>
          <ul class="space-y-2">
            <li v-for="(d, i) in l.quiz.draws" :key="i" class="flex items-center gap-2">
              <div class="min-w-0 flex-1"><LinkInput v-model="d.bank" link-to="learning.bank" :name="`Question bank ${i + 1}`" placeholder="Question bank" :label="d.bank ? banks[d.bank] : ''" @picked="$event && (banks[$event.id] = $event.label)" /></div>
              <input v-model.number="d.count" type="number" min="1" max="200" class="input w-24 shrink-0" placeholder="All" :aria-label="`How many from bank ${i + 1}`" />
              <UButton size="sm" color="neutral" variant="ghost" icon="i-lucide-x" :aria-label="`Remove question bank ${i + 1}`" @click="l.quiz.draws.splice(i, 1)" />
            </li>
          </ul>
          <UButton class="mt-2" size="sm" color="neutral" variant="ghost" icon="i-lucide-plus" @click="l.quiz.draws.push({ bank: null, count: null })">Add a question bank</UButton>
        </div>
        <div class="grid gap-4 sm:grid-cols-3">
          <FormField v-slot="x" label="To pass, %"><input :id="x.id" v-model="l.quiz.pass" inputmode="decimal" class="input" /></FormField>
          <FormField v-slot="x" label="Minutes" help="Empty for no limit."><input :id="x.id" v-model.number="l.quiz.minutes" type="number" min="1" max="600" class="input" :aria-describedby="x.describedby" /></FormField>
          <FormField v-slot="x" label="Attempts" help="Empty for no limit."><input :id="x.id" v-model.number="l.quiz.attempts" type="number" min="1" max="100" class="input" :aria-describedby="x.describedby" /></FormField>
        </div>
        <FormField v-slot="x" label="After submitting, show" help="Right answers wait until the quiz is passed or no attempts are left."><select :id="x.id" v-model="l.quiz.show" class="input" :aria-describedby="x.describedby"><option value="SCORE">Only the score</option><option value="MARKS">The points of each answer</option><option value="ANSWERS">The points and the right answers</option></select></FormField>
        <label class="flex cursor-pointer items-center gap-3 text-sm"><input v-model="l.quiz.shuffle" type="checkbox" />Mix the order of questions and choices</label>
      </fieldset>

      <fieldset v-if="l.task" class="space-y-4 border-t border-line pt-5">
        <legend class="sr-only">Assignment</legend>
        <div class="grid gap-4 sm:grid-cols-2"><FormField v-slot="x" label="Most points"><input :id="x.id" v-model="l.task.most" inputmode="decimal" class="input" /></FormField><FormField v-slot="x" label="Points to pass"><input :id="x.id" v-model="l.task.pass" inputmode="decimal" class="input" /></FormField></div>
        <label class="flex cursor-pointer items-center gap-3 text-sm"><input v-model="l.task.files" type="checkbox" />People can hand in files</label>
      </fieldset>
      <p v-if="l.kind === 'PRACTICE'" class="border-t border-line pt-5 text-sm text-quiet">Somebody watches the learner do this, and signs it on the page of that learner.</p>
      <p v-if="l.kind === 'SESSION'" class="border-t border-line pt-5 text-sm text-quiet">Plan the dates on the course's own page, after you publish. Learners choose one of them, and the lesson is done when you say that they came.</p>

      <PackageField v-if="l.kind === 'PACKAGE'" :blocks="l.blocks" :course :names @title="l.title ||= $event" @more="emit('more', $event)" />

      <div class="border-t border-line pt-5"><h3 class="mb-3 text-sm font-semibold">{{ about[l.kind] }}</h3><BlocksEditor :blocks="l.blocks" :course :names /></div>
    </div>
  </section>
</template>
