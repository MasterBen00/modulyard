<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import { put } from '../../core/api'
import type { One, RecordType, Values } from '../../core/records/types'
import { show } from '../../core/records/types'
import ValueInput from '../../core/records/ValueInput.vue'
import FormField from '../../core/ui/FormField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

const props = defineProps<{ type: RecordType; one: One }>()
const emit = defineEmits<{ saved: [] }>()
const form = useForm()
const editable = computed(() => props.type.canEdit && props.one.canEdit && !props.one.record.archived && !props.one.lockReason)
// The first message is in the conversation, the state changes with the buttons, and the owner follows the person it is assigned to.
const fields = computed(() => props.type.fields.filter((f) => !f.readOnly && f.kind !== 'LINES' && !['description', 'state', 'ownerId'].includes(f.name)))
const values = ref<Values>({})
const labels = ref<Record<string, string>>({})
const before = ref('')
let version = 0
const now = computed(() => Object.fromEntries(fields.value.map((f) => [f.name, values.value[f.name] ?? null])))
const dirty = computed(() => JSON.stringify(now.value) !== before.value)
function reset() {
  values.value = Object.fromEntries(fields.value.map((f) => [f.name, props.one.record.values[f.name] ?? null]))
  labels.value = { ...props.one.record.labels }
  version = props.one.record.version
  before.value = JSON.stringify(now.value)
}
// The ticket is read again every few seconds. That must not undo what someone is changing here.
watch(() => props.one, () => { if (!dirty.value || !before.value) reset() }, { immediate: true })
async function save() {
  const old = JSON.parse(before.value) as Values
  const changed = Object.fromEntries(Object.entries(now.value).filter(([key, value]) => JSON.stringify(value) !== JSON.stringify(old[key])))
  if (!(await form.submit(() => put(`/api/records/${props.type.key}/${props.one.record.id}`, { version, values: changed })))) return
  before.value = ''
  toast('Saved')
  emit('saved')
}
onBeforeRouteLeave(() => !dirty.value || window.confirm('Leave without saving your changes?'))
</script>

<template>
  <form class="panel space-y-4 p-5" novalidate aria-label="Details" @submit.prevent="save">
    <h2 class="font-semibold">Details</h2>
    <template v-if="editable">
      <template v-for="f in fields" :key="f.name">
        <label v-if="f.kind === 'YES_NO'" class="flex items-center gap-2.5 text-sm font-medium"><ValueInput v-model="values[f.name]" :field="f" />{{ f.title }}</label>
        <FormField v-else v-slot="x" :label="f.title" :error="form.fields.value[f.name]"><ValueInput :id="x.id" v-model="values[f.name]" :field="f" :label="labels[f.name]" :invalid="x.invalid" :describedby="x.describedby" @picked="labels[f.name] = $event?.label ?? ''" /></FormField>
      </template>
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <div v-if="dirty" class="flex gap-2"><UButton type="submit" :disabled="form.busy.value">Save</UButton><UButton color="neutral" variant="ghost" @click="reset">Undo</UButton></div>
    </template>
    <dl v-else class="space-y-2 text-sm"><div v-for="f in fields" :key="f.name"><dt class="text-quiet">{{ f.title }}</dt><dd class="break-words">{{ show(f, values[f.name], labels[f.name]) || 'Not set' }}</dd></div></dl>
  </form>
</template>
