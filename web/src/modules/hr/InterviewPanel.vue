<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { get, post } from '../../core/api'
import { formatMoment } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import FormField from '../../core/ui/FormField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { opinions, useRefresh, type SentFile } from './hr'

/** The interviewer's answer. `full` also shows who it is about, for people without the record page. */
const props = defineProps<{ type?: RecordType; record?: Rec; id?: string; full?: boolean }>()
interface Talk { applicant: string; job: string; startsAt: string; minutes: number; place: string | null; about: string | null; letter: string | null; files: SentFile[]; score: number | null; opinion: string | null; reason: string | null; mine: boolean }
const base = computed(() => `/api/hr/interviews/${props.record?.id ?? props.id}`)
const refresh = useRefresh()
const { data, error } = useQuery({ queryKey: computed(() => ['hr', 'interview', base.value, props.record?.version]), queryFn: () => get<Talk>(base.value), retry: false })
const answer = ref({ score: null as number | null, opinion: '', reason: '' })
watch(data, (d) => { if (d) answer.value = { score: d.score, opinion: d.opinion ?? '', reason: d.reason ?? '' } }, { immediate: true })
const form = useForm()
async function send() {
  if (!(await form.submit(() => post(`${base.value}/answer`, answer.value)))) return
  toast('Saved')
  await refresh()
}
</script>

<template>
  <p v-if="error" role="alert" class="panel p-5 text-sm">{{ error.message }}</p>
  <section v-else-if="data" class="panel p-5 text-sm" aria-label="The talk">
    <h2 class="text-base font-semibold">{{ data.applicant }}</h2>
    <p class="text-quiet">{{ data.job }}</p>
    <dl v-if="full" class="mt-4 space-y-2">
      <div><dt class="text-quiet">When</dt><dd>{{ formatMoment(data.startsAt) }}, {{ data.minutes }} minutes</dd></div>
      <div v-if="data.place"><dt class="text-quiet">Where</dt><dd class="break-words">{{ data.place }}</dd></div>
      <div v-if="data.about"><dt class="text-quiet">What to find out</dt><dd class="whitespace-pre-line break-words">{{ data.about }}</dd></div>
    </dl>
    <div v-if="data.letter" class="mt-4"><p class="text-quiet">Their letter</p><p class="whitespace-pre-line break-words">{{ data.letter }}</p></div>
    <ul v-if="data.files.length" class="mt-4 space-y-1"><li v-for="f in data.files" :key="f.id"><a :href="`${base}/files/${f.id}`" target="_blank" class="link break-words">{{ f.name }}</a></li></ul>
    <form v-if="data.mine" class="mt-5 space-y-4 border-t border-line pt-4" novalidate @submit.prevent="send">
      <h3 class="font-semibold">Your opinion</h3>
      <fieldset>
        <legend class="mb-1.5 font-medium">Score (required)</legend>
        <div class="flex gap-2"><label v-for="n in 5" :key="n" class="flex size-11 cursor-pointer items-center justify-center rounded-lg border border-line font-medium has-checked:border-primary has-checked:bg-primary/10 has-focus-visible:outline-2"><input v-model="answer.score" type="radio" name="score" :value="n" class="sr-only" />{{ n }}</label></div>
        <p v-if="form.fields.value.score" role="alert" class="mt-1 text-bad">{{ form.fields.value.score }}</p>
      </fieldset>
      <FormField v-slot="x" label="Would you hire them?" required :error="form.fields.value.opinion"><select :id="x.id" v-model="answer.opinion" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby"><option value="">Choose</option><option v-for="(title, key) in opinions" :key="key" :value="key">{{ title }}</option></select></FormField>
      <FormField v-slot="x" label="Why?" required :error="form.fields.value.reason"><textarea :id="x.id" v-model="answer.reason" class="input min-h-28" maxlength="10000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :disabled="form.busy.value">Save my opinion</UButton>
    </form>
    <p v-else-if="data.opinion && full" class="mt-4">{{ data.score }} of 5, {{ opinions[data.opinion] }}</p>
  </section>
</template>
