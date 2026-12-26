<script setup lang="ts">
import { useTemplateRef } from 'vue'

defineProps<{ label: string; accept?: string; multiple?: boolean; busy?: boolean; main?: boolean; icon?: string }>()
defineEmits<{ change: [event: Event] }>()
const input = useTemplateRef<HTMLInputElement>('input')
</script>

<template>
  <UButton :icon="icon ?? 'i-lucide-upload'" :loading="busy" :color="main ? 'primary' : 'neutral'" :variant="main ? 'solid' : 'outline'" @click="input?.click()">{{ label }}</UButton>
  <input ref="input" type="file" :accept :multiple :disabled="busy" class="hidden" @change="$emit('change', $event)" />
</template>
