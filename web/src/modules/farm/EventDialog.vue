<script setup lang="ts">
import { computed, ref } from 'vue'
import { post } from '../../core/api'
import { today } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { EVENTS, numberOf } from './kit'

/** Something about one animal, or a count of a group. */
const props = defineProps<{ path: string; title: string; kinds: string[]; unit?: string }>()
const emit = defineEmits<{ close: []; done: [] }>()
const form = useForm()
const v = ref({ kind: props.kinds[0]!, day: today(), number: '', text: '' })
const amount = computed(() => ({ WEIGHT: `Weight, ${props.unit ?? 'kg'}`, CAME: 'How many came', COUNT: 'How many there are' })[v.value.kind])
async function save() {
  const x = v.value
  if (!(await form.submit(() => post(props.path, { kind: x.kind, day: x.day || null, number: amount.value ? numberOf(x.number) ?? 0 : null, text: x.text.trim() || null })))) return
  toast('Written down')
  emit('done')
}
</script>

<template>
  <ModalDialog :title="title" @close="emit('close')">
    <form class="space-y-4 text-sm" novalidate @submit.prevent="save">
      <FormField v-slot="x" label="What" :error="form.fields.value.kind"><select :id="x.id" v-model="v.kind" class="input"><option v-for="k in kinds" :key="k" :value="k">{{ EVENTS[k] }}</option></select></FormField>
      <div class="grid grid-cols-2 gap-3"><TextField v-model="v.day" type="date" label="On" :error="form.fields.value.day" /><TextField v-if="amount" v-model="v.number" :label="amount" inputmode="decimal" :error="form.fields.value.number" /></div>
      <TextField v-model="v.text" :label="v.kind === 'BRED' ? 'With' : 'Note'" maxlength="500" :error="form.fields.value.text" />
      <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
      <div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">Save</UButton></div>
    </form>
  </ModalDialog>
</template>
