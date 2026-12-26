<script setup lang="ts">
import { ref } from 'vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { act, drive, here } from './drive'
import PhotoButton from '../../core/ui/PhotoButton.vue'
import { shrink } from '../../core/ui/pictures'
import type { DriveStop } from './types'

const props = defineProps<{ stop: DriveStop }>()
const emit = defineEmits<{ close: [] }>()
const reason = ref('')
const note = ref('')
const photo = ref('')
const problem = ref('')
async function addPhoto([file]: File[]) {
  try { if (file) photo.value = await shrink(file) } catch { problem.value = 'This picture cannot be read. Take another one.' }
}
let saving = false
async function save() {
  if (saving) return
  if (!reason.value) return (problem.value = 'Choose why it did not work.')
  saving = true
  try {
    await act(`Did not work: ${props.stop.stop.recipient}`, { kind: 'FAILED', stopId: props.stop.stop.id, reasonId: reason.value, note: note.value.trim() || null, photos: photo.value ? [photo.value] : [], ...here.value })
    emit('close')
  } catch {
    problem.value = 'This phone could not save it. Free some space, then try again.'
  } finally {
    saving = false
  }
}
</script>

<template>
  <ModalDialog :title="`It did not work: ${stop.stop.recipient}`" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <fieldset class="space-y-2">
        <legend class="mb-1.5 text-sm font-medium">Why?</legend>
        <label v-for="r in drive?.reasons" :key="r.id" class="flex min-h-12 cursor-pointer items-center gap-3 rounded-lg border px-3" :class="reason === r.id ? 'border-brand bg-brand/5' : 'border-line'"><input v-model="reason" type="radio" name="reason" class="accent-(--ui-primary)" :value="r.id" @change="problem = ''" />{{ r.name }}</label>
        <p v-if="!drive?.reasons.length" class="text-sm text-quiet">The office has not written down any reasons yet. Call them, please.</p>
      </fieldset>
      <FormField v-slot="x" label="Note for the office"><textarea :id="x.id" v-model="note" class="input min-h-16" maxlength="1000" /></FormField>
      <div class="flex items-center gap-3"><PhotoButton :label="photo ? 'Take it again' : 'Take a photo'" @photos="addPhoto" /><span v-if="photo" class="flex items-center gap-1 text-sm text-success"><UIcon name="i-lucide-check" class="size-4" />Photo added</span></div>
      <p v-if="problem" role="alert" class="text-sm text-bad">{{ problem }}</p>
      <UButton type="submit" size="xl" block color="error" class="min-h-13">Save</UButton>
    </form>
  </ModalDialog>
</template>
