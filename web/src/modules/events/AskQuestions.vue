<script setup lang="ts">
import { computed } from 'vue'
import FormField from '../../core/ui/FormField.vue'
import type { Question, Reply } from './kit'

/** The questions of an event, once for the booking or once for each ticket. */
const props = defineProps<{ questions: Question[]; tickets: string[] }>()
const answers = defineModel<Reply[]>({ required: true })
const once = computed(() => props.questions.filter((q) => !q.each))
const each = computed(() => props.questions.filter((q) => q.each))
const said = (q: Question, ticket: number | null) => answers.value.find((a) => a.question === q.id && a.ticket === ticket)?.text ?? ''
function say(q: Question, ticket: number | null, text: string) { answers.value = [...answers.value.filter((a) => a.question !== q.id || a.ticket !== ticket), ...(text ? [{ question: q.id, ticket, text }] : [])] }
const groups = computed(() => [...(once.value.length ? [{ title: '', ticket: null as number | null, questions: once.value }] : []), ...(each.value.length ? props.tickets.map((t, i) => ({ title: `Ticket ${i + 1}, ${t}`, ticket: i as number | null, questions: each.value })) : [])])
</script>

<template>
  <fieldset v-for="g in groups" :key="String(g.ticket)" class="space-y-4"><legend v-if="g.title" class="mb-2 font-medium">{{ g.title }}</legend>
    <FormField v-for="q in g.questions" :key="q.id" v-slot="x" :label="q.text" :required="q.needed">
      <select v-if="q.kind !== 'TEXT'" :id="x.id" class="input" :value="said(q, g.ticket)" @change="say(q, g.ticket, ($event.target as HTMLSelectElement).value)"><option value="">Choose</option><option v-for="c in q.kind === 'YES_NO' ? ['Yes', 'No'] : q.choices" :key="c">{{ c }}</option></select>
      <input v-else :id="x.id" class="input" maxlength="1000" :value="said(q, g.ticket)" @input="say(q, g.ticket, ($event.target as HTMLInputElement).value)">
    </FormField></fieldset>
</template>
