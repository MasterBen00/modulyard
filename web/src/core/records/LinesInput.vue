<script setup lang="ts">
import { computed } from 'vue'
import FormField from '../ui/FormField.vue'
import { counts, isNumber, show, startOf, titleOf, type Field, type Values } from './types'
import ValueInput from './ValueInput.vue'

const props = defineProps<{ field: Field; errors: Record<string, string>; disabled?: boolean; record?: Values }>()
const lines = defineModel<Values[]>({ required: true })
let next = 0
const keys = new WeakMap<object, number>()
const keyOf = (line: Values) => keys.get(line) ?? (keys.set(line, next), next++)
const add = () => (lines.value = [...lines.value, Object.fromEntries(props.field.lines.map((f) => [f.name, startOf(f)]))])
const drop = (index: number) => (lines.value = lines.value.filter((_, i) => i !== index))
// Lines that cannot be changed need only the columns that hold something.
const filled = (f: Field) => lines.value.some((l) => { const v = l[f.name]; return v !== null && v !== undefined && v !== '' && v !== false && !(f.readOnly && isNumber(f) && Number(v) === 0) })
// An item and its description are one thing to a reader, and sections are headings.
const itemInText = computed(() => props.disabled && props.field.lines.some((f) => f.name === 'description') && lines.value.every((l) => l.description))
const used = computed(() => props.field.lines.filter((f) => counts(f, props.record ?? {})))
const columns = computed(() => (props.disabled ? used.value.filter((f) => filled(f) && f.name !== 'section' && !(f.name === 'itemId' && itemInText.value)) : used.value))
const itemType = computed(() => props.field.lines.find((f) => f.name === 'itemId')?.linkTo)
const heading = (row: number) => { const now = lines.value[row]!.section; return props.disabled && now && now !== lines.value[row - 1]?.section ? String(now) : '' }
const problem = (row: number, name: string) => props.errors[`${props.field.name}.${row}.${name}`]
</script>

<template>
  <fieldset class="min-w-0">
    <legend class="mb-2 text-sm font-medium">{{ field.title }}</legend>
    <p v-if="errors[field.name]" class="mb-2 text-sm text-bad">{{ errors[field.name] }}</p>
    <div v-if="!disabled && used.length > 4" class="space-y-3">
      <div v-for="(line, row) in lines" :key="keyOf(line)" class="relative grid gap-3 rounded-lg border border-line bg-raised/30 p-4 pr-12 sm:grid-cols-3">
        <FormField v-for="f in used.filter((l) => !l.readOnly || line[l.name])" :key="f.name" v-slot="x" :label="titleOf(f, record)" :error="problem(row, f.name)">
          <output v-if="disabled || f.readOnly" :id="x.id" class="text-sm">{{ show(f, line[f.name], line[`${f.name}Label`] as string, record) || 'Not set' }}</output>
          <ValueInput v-else :id="x.id" v-model="line[f.name]" :field="f" :label="line[`${f.name}Label`] as string" :invalid="x.invalid" :describedby="x.describedby" @picked="line[`${f.name}Label`] = $event?.label" />
        </FormField>
        <UButton v-if="!disabled" class="absolute top-2 right-2" color="neutral" variant="ghost" icon="i-lucide-trash-2" :aria-label="`Remove line ${row + 1}`" @click="drop(row)" />
      </div>
      <UButton v-if="!disabled" color="neutral" variant="outline" icon="i-lucide-plus" @click="add">Add a line</UButton>
    </div>
    <div v-else :tabindex="disabled ? 0 : undefined" class="overflow-x-auto pb-1" :class="!disabled && lines.length > 0 && 'min-h-40'">
      <table v-if="lines.length" class="table stack" role="table">
        <thead class="max-sm:sr-only!" role="rowgroup"><tr role="row"><th v-for="f in columns" :key="f.name" scope="col" role="columnheader" :class="isNumber(f) && 'text-right'">{{ titleOf(f, record) }}</th><th v-if="!disabled"><span class="sr-only">Remove</span></th></tr></thead>
        <tbody role="rowgroup">
          <template v-for="(line, row) in lines" :key="keyOf(line)">
          <tr v-if="heading(row)" role="row"><th role="rowheader" :colspan="columns.length" scope="colgroup" class="pt-4 text-left font-semibold text-ink">{{ heading(row) }}</th></tr>
          <tr class="align-top" role="row">
            <td v-for="(f, i) in columns" :key="f.name" role="cell" :data-label="disabled && !i ? undefined : titleOf(f, record)" :class="[isNumber(f) ? ['text-right tabular-nums', !disabled && 'min-w-28'] : disabled ? 'min-w-24' : 'min-w-44']">
              <RouterLink v-if="itemInText && f.name === 'description' && line.itemId && itemType" :to="`/r/${itemType}/${line.itemId}`" class="link">{{ line.description }}</RouterLink>
              <template v-else-if="disabled || f.readOnly">{{ show(f, line[f.name], line[`${f.name}Label`] as string, record) }}</template>
              <template v-else>
                <ValueInput :id="`${field.name}-${row}-${f.name}`" v-model="line[f.name]" :field="f" :name="`${f.title}, line ${row + 1}`" :label="line[`${f.name}Label`] as string" :invalid="!!problem(row, f.name)" @picked="line[`${f.name}Label`] = $event?.label" />
                <p v-if="problem(row, f.name)" class="mt-1 text-left text-sm text-bad">{{ problem(row, f.name) }}</p>
              </template>
            </td>
            <td v-if="!disabled" role="cell" class="max-sm:ml-auto"><UButton color="neutral" variant="ghost" icon="i-lucide-trash-2" :aria-label="`Remove line ${row + 1}`" @click="drop(row)" /></td>
          </tr>
          </template>
        </tbody>
      </table>
      <UButton color="neutral" variant="outline" icon="i-lucide-plus" v-if="!disabled" class="mt-2" @click="add">Add a line</UButton>
    </div>
  </fieldset>
</template>
