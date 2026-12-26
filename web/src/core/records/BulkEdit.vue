<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { post } from '../api'
import FormField from '../ui/FormField.vue'
import ModalDialog from '../ui/ModalDialog.vue'
import { useForm } from '../ui/form'
import type { RecordType } from './types'
import ValueInput from './ValueInput.vue'

const props = defineProps<{ type: RecordType; ids: string[] }>()
const emit = defineEmits<{ close: []; done: [] }>()
const fields = props.type.fields.filter((f) => !f.readOnly && f.kind !== 'LINES')
const name = ref(fields[0]!.name)
const field = computed(() => fields.find((f) => f.name === name.value)!)
const value = ref<unknown>(null)
const label = ref<string>()
watch(name, () => { value.value = field.value.kind === 'YES_NO' ? false : null; label.value = undefined }, { immediate: true })
const form = useForm()
const save = async () => { if (await form.submit(() => post(`/api/records/${props.type.key}/bulk`, { ids: props.ids, values: { [name.value]: value.value } }))) emit('done') }
</script>

<template>
  <ModalDialog :title="`Change ${ids.length} ${ids.length === 1 ? 'record' : 'records'}`" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="save">
      <p v-if="form.problem.value && !form.fields.value[name]" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <FormField v-slot="f" label="Field"><select :id="f.id" v-model="name" class="input"><option v-for="x in fields" :key="x.name" :value="x.name">{{ x.title }}</option></select></FormField>
      <FormField v-slot="f" label="New value" :help="field.required ? undefined : 'Leave empty to clear it.'" :error="form.fields.value[name]"><ValueInput :id="f.id" :key="name" v-model="value" :field :label :invalid="f.invalid" :describedby="f.describedby" @picked="label = $event?.label" /></FormField>
      <UButton type="submit"  :disabled="form.busy.value">Change {{ ids.length }} {{ ids.length === 1 ? "record" : "records" }}</UButton>
    </form>
  </ModalDialog>
</template>
