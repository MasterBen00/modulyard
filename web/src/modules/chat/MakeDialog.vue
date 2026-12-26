<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { api, type Chosen, type Message } from './chat'
import RecordChoice from './RecordChoice.vue'

const props = defineProps<{ message: Message }>()
const emit = defineEmits<{ close: [] }>()
const form = useForm()
const can = useQuery({ queryKey: ['chat', 'make'], queryFn: () => get<{ ticket: boolean }>(`${api}/make`) })
const kind = ref<'TASK' | 'NOTE' | 'TICKET'>('TASK')
const kinds = computed(() => [['TASK', 'Task'], ['NOTE', 'Note'], ...(can.data.value?.ticket ? [['TICKET', 'Ticket']] : [])] as ['TASK' | 'NOTE' | 'TICKET', string][])
const first = props.message.text.split('\n')[0]!.replace(/[*_`]/g, '').trim()
const title = ref(first.slice(0, 200))
const text = ref(`${props.message.text}\n\nFrom ${props.message.person} in team chat`.trim().slice(0, 9000))
const onRecord = ref(false)
const record = ref<Chosen | null>(null)
const assignee = ref<string | null>(null)
const dueOn = ref('')
const readers = computed(() => (kind.value === 'TICKET' ? 'Everyone who may see the ticket can read this copy, also people outside the chat.' : onRecord.value ? 'Everyone who may see the record can read this copy, also people outside the chat.'
  : kind.value === 'TASK' ? 'The task comes with a note. Whoever does the task owns it, and people with rights to all notes can read it too.' : 'You own the note. People with rights to all notes can read it too.'))

async function make() {
  const worked = await form.submit(() => post(`${api}/messages/${props.message.id}/make`, {
    kind: kind.value, title: title.value, text: kind.value === 'TASK' && onRecord.value ? null : text.value, assignee: kind.value === 'TASK' ? assignee.value : null, dueOn: (kind.value === 'TASK' && dueOn.value) || null,
    ...(onRecord.value && kind.value !== 'TICKET' && record.value ? { recordType: record.value.type, recordId: record.value.id } : {}),
  }))
  if (!worked) return
  toast({ TASK: 'Task added', NOTE: 'Note added', TICKET: 'Ticket added' }[kind.value])
  emit('close')
}
</script>

<template>
  <ModalDialog title="Turn into" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="make">
      <div class="flex flex-wrap gap-x-5 gap-y-2 text-sm" role="radiogroup" aria-label="What to make"><label v-for="[k, name] in kinds" :key="k" class="flex items-center gap-2"><input v-model="kind" type="radio" name="make" :value="k" class="accent-brand" />{{ name }}</label></div>
      <TextField v-model="title" label="Title" required maxlength="200" :error="form.fields.value.title ?? form.fields.value.subject" />
      <FormField v-if="!(kind === 'TASK' && onRecord)" v-slot="x" label="Text" :error="form.fields.value.text ?? form.fields.value.description"><textarea :id="x.id" v-model="text" rows="4" class="input" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
      <div v-if="kind === 'TASK'" class="grid gap-3 sm:grid-cols-2">
        <FormField v-slot="x" label="Who does it" :error="form.fields.value.assigneeId"><LinkInput :id="x.id" v-model="assignee" link-to="platform.member" placeholder="You" /></FormField>
        <TextField v-model="dueOn" label="Until" type="date" />
      </div>
      <template v-if="kind !== 'TICKET'">
        <label class="flex items-center gap-2 text-sm"><input v-model="onRecord" type="checkbox" />Add it to a record</label>
        <RecordChoice v-if="onRecord" v-model="record" />
      </template>
      <p class="text-sm text-quiet">{{ readers }}</p>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton type="submit" :loading="form.busy.value" :disabled="onRecord && kind !== 'TICKET' && !record">Add {{ kinds.find((k) => k[0] === kind)?.[1].toLowerCase() }}</UButton>
    </form>
  </ModalDialog>
</template>
