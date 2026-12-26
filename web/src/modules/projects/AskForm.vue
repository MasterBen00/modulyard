<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'

/** One request form, for people inside and outside the company. */
interface Question { id: string; name: string; kind: 'TEXT' | 'LONG' | 'NUMBER' | 'DATE' | 'CHOICE' | 'YES_NO'; choices: string[]; needed: boolean }
interface Form { company: string; name: string; intro: string | null; questions: Question[] }
const props = defineProps<{ base: string; outside?: boolean }>()
const { data, error } = useQuery({ queryKey: ['ask', props.base], queryFn: () => get<Form>(props.base), retry: false, refetchOnWindowFocus: false })
watch(data, (d) => { if (d) document.title = props.outside ? `${d.name}, ${d.company}` : d.name }, { immediate: true })
const values = ref({ title: '', name: '', email: '', website: '' })
const answers = ref<Record<string, string>>({})
const form = useForm()
const sent = ref<{ text: string; task: string | null } | null>(null)
const send = () => form.submit(async () => { sent.value = await post<{ text: string; task: string | null }>(props.base, { ...values.value, answers: Object.fromEntries(Object.entries(answers.value).map(([k, v]) => [k, String(v)])) }) })
function again() {
  sent.value = null
  values.value.title = ''
  answers.value = {}
}
const picks = (q: Question) => (q.kind === 'YES_NO' ? ['Yes', 'No'] : q.choices)
</script>

<template>
  <div v-if="error" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This form is not available</h1><p class="mt-2 text-sm text-quiet">{{ error.message }}</p></div>
  <USkeleton v-else-if="!data" class="h-96 w-full rounded-xl" aria-label="Loading" />
  <div v-else-if="sent" role="status" class="panel p-6">
    <UIcon name="i-lucide-circle-check" class="mb-3 size-7 text-success" />
    <p class="whitespace-pre-wrap break-words">{{ sent.text }}</p>
    <div class="mt-4 flex flex-wrap gap-2"><UButton v-if="sent.task" :to="`/r/projects.task/${sent.task}`">Open the task</UButton><UButton color="neutral" variant="outline" @click="again">Send another one</UButton></div>
  </div>
  <template v-else>
    <header class="mb-6"><p v-if="outside" class="text-sm text-quiet">{{ data.company }}</p><h1 class="text-2xl font-semibold tracking-tight break-words">{{ data.name }}</h1><p v-if="data.intro" class="mt-2 text-sm whitespace-pre-wrap break-words text-quiet">{{ data.intro }}</p></header>
    <form class="panel space-y-4 p-5 sm:p-6" novalidate @submit.prevent="send">
      <TextField v-model="values.title" label="What do you need, in a few words?" required maxlength="200" :error="form.fields.value.title" />
      <template v-for="q in data.questions" :key="q.id">
        <FormField v-if="q.kind === 'LONG'" v-slot="x" :label="q.name" :required="q.needed" :error="form.fields.value[q.id]"><textarea :id="x.id" v-model="answers[q.id]" class="input min-h-28" maxlength="5000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <FormField v-else-if="q.kind === 'CHOICE' || q.kind === 'YES_NO'" v-slot="x" :label="q.name" :required="q.needed" :error="form.fields.value[q.id]"><select :id="x.id" v-model="answers[q.id]" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby"><option :value="undefined">Choose</option><option v-for="c in picks(q)" :key="c">{{ c }}</option></select></FormField>
        <TextField v-else :model-value="answers[q.id] ?? ''" :label="q.name" :required="q.needed" :type="q.kind === 'DATE' ? 'date' : 'text'" :inputmode="q.kind === 'NUMBER' ? 'decimal' : undefined" maxlength="500" :error="form.fields.value[q.id]" @update:model-value="answers[q.id] = String($event ?? '')" />
      </template>
      <template v-if="outside">
        <TextField v-model="values.name" label="Your name" required autocomplete="name" maxlength="200" :error="form.fields.value.name" />
        <TextField v-model="values.email" label="Email" type="email" required autocomplete="email" maxlength="254" help="We tell you here when it is done." :error="form.fields.value.email" />
        <div class="absolute -left-[9999px] h-px w-px overflow-hidden" aria-hidden="true"><input v-model="values.website" name="website" tabindex="-1" autocomplete="off" /></div>
      </template>
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value">Send</UButton>
    </form>
  </template>
</template>
