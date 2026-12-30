<script setup lang="ts">
import { ref } from 'vue'
import { post } from '../../core/api'
import { today } from '../../core/format'
import LinkInput from '../../core/records/LinkInput.vue'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { many } from './kit'

/** Animals go to another group. */
const props = defineProps<{ animals: { id: string; name: string }[]; chosen?: boolean }>()
const emit = defineEmits<{ close: []; done: [] }>()
const form = useForm()
const v = ref({ herd: null as string | null, day: today(), who: props.chosen ? props.animals.map((a) => a.id) : [] as string[] })
async function save() {
  if (!(await form.submit(() => post('/api/farm/move', { animals: v.value.who, herd: v.value.herd, day: v.value.day || null })))) return
  toast(`${many(v.value.who.length, 'animal')} moved`)
  emit('done')
}
</script>

<template>
  <ModalDialog title="Move to another group" @close="emit('close')">
    <form class="space-y-4 text-sm" novalidate @submit.prevent="save">
      <p v-if="chosen">{{ animals.map((a) => a.name).join(', ') }}</p>
      <fieldset v-else><legend class="mb-1 font-medium">Which animals</legend><div class="max-h-60 space-y-1.5 overflow-y-auto rounded-md border border-line p-3"><label v-for="a in animals" :key="a.id" class="flex items-center gap-2"><input v-model="v.who" type="checkbox" :value="a.id">{{ a.name }}</label></div></fieldset>
      <FormField v-slot="x" label="To" :error="form.fields.value.herd"><LinkInput v-bind="x" v-model="v.herd" link-to="farm.herd" /></FormField>
      <TextField v-model="v.day" type="date" label="On" :error="form.fields.value.day" />
      <p v-if="form.problem.value && !form.fields.value.herd && !form.fields.value.day" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <div class="flex justify-end"><UButton type="submit" :disabled="!v.who.length" :loading="form.busy.value">Move</UButton></div>
    </form>
  </ModalDialog>
</template>
