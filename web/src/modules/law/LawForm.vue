<script setup lang="ts">
import { computed, ref } from 'vue'
import FormField from '../../core/ui/FormField.vue'
import { useForm } from '../../core/ui/form'
import type { Option } from './office'

export interface Input { key: string; label: string; type?: string; options?: Option[]; required?: boolean; help?: string }
type Values = Record<string, string | boolean>
const props = defineProps<{ fields: Input[]; label: string; initial?: Values; save: (values: Values) => Promise<unknown>; keep?: boolean }>()
const entered = ref<Values>({})
const values = computed<Values>(() => ({ ...props.initial, ...entered.value }))
const form = useForm()
const showProblem = computed(() => Object.keys(form.fields.value).filter((key) => !props.fields.some((f) => f.key === key)))
const done = ref(false)
function change(key: string, value: string | boolean) {
  entered.value[key] = value
  if (form.fields.value[key]) delete form.fields.value[key]
  done.value = false
}
async function submit() {
  done.value = false
  if (await form.submit(() => props.save(values.value))) {
    done.value = true
    if (!props.keep) entered.value = {}
  }
}
</script>

<template>
  <form class="space-y-3" :aria-label="label" novalidate @submit.prevent="submit">
    <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
      <FormField v-for="f in fields" :key="f.key" v-slot="control" :label="f.label" :required="f.required" :help="f.help" :error="form.fields.value[f.key]" :class="f.type === 'area' ? 'sm:col-span-2' : 'min-w-0'">
        <select v-if="f.options" :id="control.id" class="input w-full" :value="String(values[f.key] ?? '')" :aria-invalid="control.invalid" :aria-describedby="control.describedby" @change="change(f.key, ($event.target as HTMLSelectElement).value)">
          <option value="">Choose</option><option v-for="o in f.options" :key="o.id" :value="o.id">{{ o.name }}</option>
        </select>
        <textarea v-else-if="f.type === 'area'" :id="control.id" class="input min-h-20 w-full" :value="String(values[f.key] ?? '')" :aria-invalid="control.invalid" :aria-describedby="control.describedby" @input="change(f.key, ($event.target as HTMLTextAreaElement).value)" />
        <input v-else-if="f.type === 'checkbox'" :id="control.id" type="checkbox" class="size-4" :checked="!!values[f.key]" :aria-invalid="control.invalid" :aria-describedby="control.describedby" @change="change(f.key, ($event.target as HTMLInputElement).checked)">
        <input v-else :id="control.id" class="input w-full min-w-0" :type="f.type === 'money' ? 'text' : f.type || 'text'" :inputmode="f.type === 'money' ? 'decimal' : undefined" :value="String(values[f.key] ?? '')" :aria-invalid="control.invalid" :aria-describedby="control.describedby" @input="change(f.key, ($event.target as HTMLInputElement).value)">
      </FormField>
    </div>
    <div class="flex flex-wrap items-center gap-3"><UButton type="submit" :loading="form.busy.value">{{ label }}</UButton><span v-if="done" class="text-success" role="status">Saved</span></div>
    <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p>
    <p v-for="key in showProblem" :key="key" role="alert" class="text-bad">{{ form.fields.value[key] }}</p>
  </form>
</template>
