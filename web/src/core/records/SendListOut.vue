<script setup lang="ts">
import { computed, reactive } from 'vue'
import { useRouter } from 'vue-router'
import { post } from '../api'
import { useForm } from '../ui/form'
import FormField from '../ui/FormField.vue'
import ModalDialog from '../ui/ModalDialog.vue'
import TextField from '../ui/TextField.vue'
import { toast } from '../ui/toast'
import type { RecordType } from './types'

/** Gives this list, with its columns and filters, to another system: at a secret address or on the file server. */
const props = defineProps<{ type: RecordType; fields: string[]; query: unknown }>()
const emit = defineEmits<{ close: [] }>()
const router = useRouter()
const form = reactive({ title: props.type.pluralTitle, place: 'address', format: 'json', lines: true, fileName: `${props.type.key.replace('.', '-')}.csv`, everyMinutes: 1440 })
const lines = computed(() => props.type.fields.filter((f) => f.kind === 'LINES').map((f) => f.name))
const { busy, problem, fields, submit } = useForm()
async function save() {
  const names = props.fields.filter((f) => props.type.fields.some((x) => x.name === f && x.kind !== 'LINES'))
  const files = form.place === 'files'
  if (!(await submit(() => post('/api/connections/lists-out', {
    title: form.title, recordType: props.type.key, fields: form.format === 'json' && form.lines ? [...names, ...lines.value] : names, query: props.query, format: form.format, place: form.place,
    fileName: files ? form.fileName : null, everyMinutes: files ? Number(form.everyMinutes) : null,
  })))) return
  toast('The list goes out now')
  emit('close')
  await router.push('/settings/connections')
}
</script>

<template>
  <ModalDialog title="Send to another system" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <p class="text-sm text-quiet">The columns and filters you see now go with it. The list is always up to date when it is read.</p>
      <TextField v-model="form.title" label="Name" :error="fields.title" />
      <FormField v-slot="f" label="Where it goes" :error="fields.place"><select :id="f.id" v-model="form.place" class="input"><option value="address">The other system reads it at a secret address</option><option value="files">We put it on our file server</option></select></FormField>
      <FormField v-slot="f" label="Format"><select :id="f.id" v-model="form.format" class="input"><option value="json">JSON, for programs</option><option value="csv">CSV, for spreadsheets</option></select></FormField>
      <label v-if="lines.length && form.format === 'json'" class="flex items-center gap-2 text-sm"><input v-model="form.lines" type="checkbox" /> With the lines of each {{ type.title.toLowerCase() }}</label>
      <template v-if="form.place === 'files'">
        <TextField v-model="form.fileName" label="File name" :error="fields.fileName" />
        <FormField v-slot="f" label="How often" :error="fields.everyMinutes"><select :id="f.id" v-model="form.everyMinutes" class="input"><option :value="60">Every hour</option><option :value="360">Every 6 hours</option><option :value="1440">Every day</option><option :value="10080">Every week</option></select></FormField>
      </template>
      <p v-else class="text-sm text-quiet">Whoever knows the address can read the list. You find it under Connections and can change or stop it there.</p>
      <p v-if="problem" role="alert" class="text-sm text-bad">{{ problem }}</p>
      <UButton type="submit" :disabled="busy">Send it out</UButton>
    </form>
  </ModalDialog>
</template>
