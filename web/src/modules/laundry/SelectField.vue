<script setup lang="ts">
import FormField from '../../core/ui/FormField.vue'

defineProps<{ label: string; error?: string; required?: boolean; placeholder?: string; options: { value: string; label: string }[] }>()
const model = defineModel<string>({ required: true })
</script>

<template>
  <FormField v-slot="f" :label :error :required>
    <select :id="f.id" v-model="model" class="input min-w-0 w-full" :aria-invalid="f.invalid" :aria-describedby="f.describedby">
      <option v-if="placeholder !== undefined" value="">{{ placeholder }}</option>
      <option v-for="o in options" :key="o.value" :value="o.value">{{ o.label }}</option>
    </select>
  </FormField>
</template>
