<script setup lang="ts">
import { fromWallClock, toWallClock } from '../format'
import FileInput from './FileInput.vue'
import LinkInput from './LinkInput.vue'
import { isNumber, type Field } from './types'

/** The right input for any kind of field except lines. */
defineProps<{ field: Field; id?: string; label?: string; disabled?: boolean; invalid?: boolean; describedby?: string; name?: string }>()
const model = defineModel<unknown>({ required: true })
defineEmits<{ picked: [option: { id: string; label: string } | null] }>()
const text = (event: Event) => (model.value = (event.target as HTMLInputElement).value || null)
</script>

<template>
  <LinkInput v-if="field.kind === 'LINK'" :id :link-to="field.linkTo!" :where="field.linkWhere" :model-value="(model as string | null) ?? null" :label :disabled :invalid :describedby :name @update:model-value="model = $event" @picked="$emit('picked', $event)" />
  <FileInput v-else-if="field.kind === 'FILE'" :id :model-value="(model as string | null) ?? null" :disabled :name :describedby @update:model-value="model = $event" />
  <select v-else-if="field.kind === 'CHOICE'" :id class="input" :value="model ?? ''" :disabled :aria-label="name" :aria-invalid="invalid" :aria-describedby="describedby" @change="text">
    <option value="" :disabled="field.required">Choose…</option>
    <option v-for="c in field.choices" :key="c.value" :value="c.value">{{ c.title }}</option>
  </select>
  <input v-else-if="field.kind === 'YES_NO'" :id type="checkbox" class="size-5 accent-brand" :checked="!!model" :disabled :aria-label="name" :aria-describedby="describedby" @change="model = ($event.target as HTMLInputElement).checked" />
  <UInputTags v-else-if="field.kind === 'TAGS'" :id :model-value="(model as string[] | null) ?? []" :disabled :max-length="60" add-on-blur add-on-paste delimiter="," class="min-h-9 w-full" :placeholder="field.example ? `Such as ${field.example}` : 'Type and press Enter'" :aria-label="name" :aria-describedby="describedby" @update:model-value="model = $event?.length ? $event : null" />
  <textarea v-else-if="field.kind === 'LONG_TEXT'" :id :placeholder="field.example && `Such as ${field.example}`" class="input min-h-24" rows="3" :value="(model as string) ?? ''" :disabled :aria-label="name" :aria-invalid="invalid" :aria-describedby="describedby" @input="text" />
  <input v-else-if="field.kind === 'MOMENT'" :id type="datetime-local" class="input" :value="toWallClock(model as string | null)" :disabled :aria-label="name" :aria-invalid="invalid" :aria-describedby="describedby" @change="model = fromWallClock(($event.target as HTMLInputElement).value)" />
  <input
    v-else :id :placeholder="field.example && `Such as ${field.example}`" class="input" :class="isNumber(field) && 'text-right tabular-nums'"
    :type="field.kind === 'DATE' ? 'date' : field.kind === 'EMAIL' ? 'email' : field.kind === 'PHONE' ? 'tel' : 'text'"
    :inputmode="field.kind === 'WHOLE_NUMBER' ? 'numeric' : isNumber(field) ? 'decimal' : undefined"
    :value="(model as string) ?? ''" :disabled :aria-label="name" :aria-invalid="invalid" :aria-describedby="describedby" @input="text"
  />
</template>
