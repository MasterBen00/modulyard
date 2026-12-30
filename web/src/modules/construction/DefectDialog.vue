<script setup lang="ts">
import { ref } from 'vue'
import { post } from '../../core/api'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PhotoButton from '../../core/ui/PhotoButton.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { STAGES } from './kit'

/** A defect in half a minute: a photo, a few words, who repairs it. */
const props = defineProps<{ project: string; drawing?: string; at?: { x: number; y: number } }>()
const emit = defineEmits<{ close: []; done: [] }>()
const photo = ref<File | null>(null)
const name = ref('')
const place = ref('')
const who = ref<string | null>(null)
const due = ref('')
const urgent = ref(false)
const stage = ref('BUILDING')
const send = ref(true)
const form = useForm()
async function save() {
  const body = new FormData()
  body.append('name', name.value)
  body.append('stage', stage.value)
  body.append('urgent', String(urgent.value))
  body.append('send', String(send.value && !!who.value))
  if (place.value) body.append('place', place.value)
  if (who.value) body.append('contactId', who.value)
  if (due.value) body.append('dueOn', due.value)
  if (photo.value) body.append('file', photo.value)
  if (props.drawing && props.at) { body.append('drawingId', props.drawing); body.append('x', String(props.at.x)); body.append('y', String(props.at.y)) }
  if (!(await form.submit(() => post(`/api/construction/projects/${props.project}/defects`, body)))) return
  toast(send.value && who.value ? 'Saved and sent' : 'Saved')
  emit('done')
}
</script>

<template>
  <ModalDialog title="New defect" @close="emit('close')">
    <form class="space-y-4 text-sm" novalidate @submit.prevent="save">
      <p class="flex items-center gap-3"><PhotoButton label="Photo" @photos="photo = $event[0] ?? null" /><span v-if="photo" class="break-all text-quiet">{{ photo.name }}</span></p>
      <TextField v-model="name" label="What is wrong?" required maxlength="300" :error="form.fields.value.name" />
      <TextField v-model="place" label="Where?" placeholder="Such as floor 2, bathroom" maxlength="300" :error="form.fields.value.place" />
      <FormField v-slot="x" label="Who repairs it?" help="Left empty, our own people." :error="form.fields.value.contactId"><LinkInput :id="x.id" v-model="who" link-to="contacts.contact" /></FormField>
      <div class="grid grid-cols-2 gap-3"><TextField v-model="due" type="date" label="Until" :error="form.fields.value.dueOn" /><FormField v-slot="x" label="Found"><select :id="x.id" v-model="stage" class="input"><option v-for="[k, t] in STAGES" :key="k" :value="k">{{ t }}</option></select></FormField></div>
      <label class="flex items-center gap-2"><input v-model="urgent" type="checkbox">Urgent</label><label v-if="who" class="flex items-center gap-2"><input v-model="send" type="checkbox">Send it to them now</label>
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <div class="flex justify-end"><UButton type="submit" class="min-h-11" :loading="form.busy.value">Save the defect</UButton></div>
    </form>
  </ModalDialog>
</template>
