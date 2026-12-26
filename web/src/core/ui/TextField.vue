<script setup lang="ts">
import FormField from './FormField.vue'

defineOptions({ inheritAttrs: false })
defineProps<{ label: string; error?: string; help?: string; required?: boolean }>()
const model = defineModel<string>({ required: true })
</script>

<template>
  <FormField v-slot="f" :label :error :help :required>
    <input :id="f.id" v-model="model" class="input" :aria-invalid="f.invalid" :aria-describedby="f.describedby" v-bind="$attrs" />
  </FormField>
</template>
