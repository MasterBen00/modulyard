<script setup lang="ts">
import { ref } from 'vue'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'

/** Questions before a visit, and what the customer agrees to. */
export interface Form { questions: { id: string; question: string; kind: 'TEXT' | 'YES_NO' | 'CHOICE'; choices: string[]; needed: boolean }[]; agreement: string | null; sentAt: string | null }
defineProps<{ form: Form; problems: Record<string, string>; busy: boolean }>()
const emit = defineEmits<{ send: [body: object] }>()
const name = ref('')
const answers = ref<Record<string, string>>({})
const agreed = ref(false)
</script>

<template>
  <form class="mt-4 space-y-5" novalidate @submit.prevent="emit('send', { name, answers, agreed })">
    <template v-for="q in form.questions" :key="q.id">
      <FormField v-if="q.kind === 'TEXT'" v-slot="x" :label="q.question" :required="q.needed" :error="problems[q.id]"><textarea :id="x.id" v-model="answers[q.id]" class="input min-h-16" maxlength="5000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <fieldset v-else class="text-sm" :aria-describedby="problems[q.id] ? `${q.id}-note` : undefined">
        <legend class="mb-1.5 font-medium">{{ q.question }}<span v-if="q.needed" class="font-normal text-quiet"> (required)</span></legend>
        <label v-for="c in q.kind === 'YES_NO' ? ['Yes', 'No'] : q.choices" :key="c" class="mr-5 inline-flex items-center gap-2 py-1"><input v-model="answers[q.id]" type="radio" :name="q.id" :value="c" />{{ c }}</label>
        <p v-if="problems[q.id]" :id="`${q.id}-note`" role="alert" class="mt-1 text-bad">{{ problems[q.id] }}</p>
      </fieldset>
    </template>
    <div v-if="form.agreement" class="rounded-lg border border-line p-4 text-sm">
      <p class="max-h-60 overflow-y-auto whitespace-pre-line break-words" tabindex="0">{{ form.agreement }}</p>
      <label class="mt-3 flex items-start gap-2.5 border-t border-line pt-3 font-medium"><input v-model="agreed" type="checkbox" class="mt-0.5" :aria-invalid="!!problems.agreed" />I have read this and agree</label>
      <p v-if="problems.agreed" role="alert" class="mt-1 pl-6 text-bad">{{ problems.agreed }}</p>
    </div>
    <TextField v-model="name" label="Your name" required autocomplete="name" maxlength="200" :error="problems.name" />
    <UButton type="submit" :loading="busy">Send</UButton>
  </form>
</template>
