<script setup lang="ts">
import { computed, reactive } from 'vue'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'
import type { Question, Typed } from './ask'

/** A few questions and one button. Most steps of a rental need no more than that. */
const props = defineProps<{ title: string; text?: string; button: string; bad?: boolean; fields: Question[]; save: (typed: Typed) => Promise<unknown> }>()
const emit = defineEmits<{ close: []; done: [] }>()
const v = reactive<Typed>(Object.fromEntries(props.fields.map((f) => [f.key, f.value ?? (f.kind === 'link' ? null : '')])))
const form = useForm()
const e = computed(() => form.fields.value)
const other = computed(() => Object.entries(e.value).filter(([k]) => !props.fields.some((f) => f.key === k)).map(([, text]) => text)[0])
async function send() {
  if (await form.submit(() => props.save(v))) emit('done')
}
</script>

<template>
  <ModalDialog :title="title" @close="emit('close')">
    <form class="space-y-4 text-sm" novalidate :aria-label="title" @submit.prevent="send">
      <p v-if="text" class="text-quiet">{{ text }}</p>
      <FormField v-for="f in fields" :key="f.key" v-slot="x" :label="f.label" :help="f.help" :required="f.required" :error="e[f.key]">
        <LinkInput v-if="f.kind === 'link'" :id="x.id" v-model="v[f.key]!" :link-to="f.to!" :where="f.where" :invalid="x.invalid" :describedby="x.describedby" />
        <select v-else-if="f.kind === 'choice'" :id="x.id" v-model="v[f.key]" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby"><option v-if="!f.required || !f.value" value="">Choose</option><option v-for="o in f.options" :key="o.id" :value="o.id">{{ o.name }}</option></select>
        <textarea v-else-if="f.kind === 'long'" :id="x.id" v-model="v[f.key]" class="input min-h-24" :aria-invalid="x.invalid" :aria-describedby="x.describedby" />
        <input v-else :id="x.id" v-model="v[f.key]" class="input" :type="f.kind === 'date' ? 'date' : f.kind === 'email' ? 'email' : 'text'" :inputmode="f.kind === 'number' ? 'decimal' : undefined" :min="f.min" :aria-invalid="x.invalid" :aria-describedby="x.describedby">
      </FormField>
      <p v-if="other || (form.problem.value && !Object.keys(e).length)" role="alert" class="text-bad">{{ other ?? form.problem.value }}</p>
      <div class="flex justify-end gap-2"><UButton color="neutral" variant="ghost" @click="emit('close')">Cancel</UButton><UButton type="submit" :color="bad ? 'error' : 'primary'" :loading="form.busy.value">{{ button }}</UButton></div>
    </form>
  </ModalDialog>
</template>
