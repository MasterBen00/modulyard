<script setup lang="ts">
import { useId } from 'vue'

defineProps<{ label: string; error?: string; help?: string; required?: boolean }>()
const id = useId()
</script>

<template>
  <div>
    <label :for="id" class="mb-1.5 block text-sm font-medium">{{ label }}<span v-if="required" class="font-normal text-quiet"> (required)</span></label>
    <slot :id="id" :invalid="!!error" :describedby="error || help ? `${id}-note` : undefined" />
    <p v-if="error || help" :id="`${id}-note`" class="mt-1.5 text-sm" :class="error ? 'text-bad' : 'text-quiet'">{{ error || help }}</p>
  </div>
</template>
