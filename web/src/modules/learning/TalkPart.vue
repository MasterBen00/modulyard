<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import { useForm } from '../../core/ui/form'
import type { Said } from './types'

const props = defineProps<{ at: string; lesson: string; active: boolean }>()
const client = useQueryClient()
const road = computed(() => `${props.at}/lessons/${props.lesson}/talk`)
const { data } = useQuery({ queryKey: computed(() => ['learning-talk', road.value]), queryFn: () => get<Said[]>(road.value), retry: false })
const form = useForm()
const text = ref('')
const answering = ref<string | null>(null)
function turn(id: string | null) { answering.value = id; text.value = ''; form.fields.value = {}; form.problem.value = '' }
const send = () => form.submit(async () => { await post(road.value, { text: text.value, answers: answering.value }); turn(null); await client.invalidateQueries({ queryKey: ['learning-talk'] }) })
const when = (moment: string) => new Intl.DateTimeFormat('en-GB', { dateStyle: 'medium', timeStyle: 'short' }).format(new Date(moment))
const who = (s: Said) => (s.mine ? 'You' : s.trainer ? `${s.who}, trainer` : s.who)
</script>

<template>
  <section class="panel mt-6 space-y-4 p-5 sm:p-7" aria-label="Questions">
    <h2 class="font-semibold">Questions</h2>
    <p v-if="data && !data.length" class="text-sm text-quiet">Nobody asked anything about this lesson yet.</p>
    <ul v-else-if="data" class="divide-y divide-line text-sm">
      <li v-for="q in data" :key="q.id" class="py-3">
        <p class="text-quiet"><span class="font-medium text-highlighted">{{ who(q) }}</span>, {{ when(q.at) }}</p>
        <p class="mt-1 whitespace-pre-line break-words">{{ q.text }}</p>
        <ul v-if="q.answers.length" class="mt-2 space-y-2 border-l-2 border-line pl-3"><li v-for="a in q.answers" :key="a.id"><p class="text-quiet"><span class="font-medium text-highlighted">{{ who(a) }}</span>, {{ when(a.at) }}</p><p class="mt-0.5 whitespace-pre-line break-words">{{ a.text }}</p></li></ul>
        <button v-if="active && answering !== q.id" type="button" class="link mt-2" @click="turn(q.id)">Answer<span class="sr-only"> {{ q.text.slice(0, 60) }}</span></button>
      </li>
    </ul>
    <form v-if="active" class="space-y-3 border-t border-line pt-4" novalidate @submit.prevent="send">
      <FormField v-slot="x" :label="answering ? 'Your answer' : 'Your question'" help="Everybody in this course can read it, with your first name." :error="form.fields.value.text"><textarea :id="x.id" v-model="text" class="input min-h-20" rows="3" maxlength="2000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <p v-if="form.problem.value && !form.fields.value.text" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <div class="flex flex-wrap gap-2"><UButton type="submit" color="neutral" variant="outline" :loading="form.busy.value">{{ answering ? 'Send answer' : 'Ask' }}</UButton><UButton v-if="answering" color="neutral" variant="ghost" @click="turn(null)">Ask something else instead</UButton></div>
    </form>
  </section>
</template>
