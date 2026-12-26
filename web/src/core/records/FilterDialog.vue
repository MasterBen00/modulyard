<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import FormField from '../ui/FormField.vue'
import ModalDialog from '../ui/ModalDialog.vue'
import { operators, type Filter, type RecordType } from './types'
import ValueInput from './ValueInput.vue'

const props = defineProps<{ type: RecordType }>()
const emit = defineEmits<{ close: []; add: [filter: Filter & { label?: string }] }>()
const fields = props.type.fields.filter((f) => f.kind !== 'LINES' && f.kind !== 'MOMENT')
const name = ref(fields[0]!.name)
const field = computed(() => fields.find((f) => f.name === name.value)!)
const choices = computed(() => operators(field.value))
const operator = ref(choices.value[0]!.value)
const value = ref<unknown>(null)
const label = ref<string>()
const needsValue = computed(() => !['empty', 'filled'].includes(operator.value))
watch(name, () => {
  operator.value = choices.value[0]!.value
  value.value = field.value.kind === 'YES_NO' ? false : null
  label.value = undefined
}, { immediate: true })
</script>

<template>
  <ModalDialog title="Add a filter" @close="emit('close')">
    <form class="space-y-4" @submit.prevent="emit('add', { field: name, operator, value: needsValue ? value : null, label })">
      <FormField v-slot="f" label="Field"><select :id="f.id" v-model="name" class="input"><option v-for="x in fields" :key="x.name" :value="x.name">{{ x.title }}</option></select></FormField>
      <FormField v-slot="f" label="Rule"><select :id="f.id" v-model="operator" class="input"><option v-for="o in choices" :key="o.value" :value="o.value">{{ o.title }}</option></select></FormField>
      <FormField v-if="needsValue" v-slot="f" label="Value"><ValueInput :id="f.id" :key="name" v-model="value" :field :label @picked="label = $event?.label" /></FormField>
      <UButton type="submit" icon="i-lucide-list-filter"  :disabled="needsValue && (value === null || value === '')">Add filter</UButton>
    </form>
  </ModalDialog>
</template>
