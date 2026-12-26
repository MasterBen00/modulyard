<script setup lang="ts">
import { ref } from 'vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useCoupon } from './till'

const emit = defineEmits<{ close: [] }>()
const code = ref('')
const problem = ref('')
async function use() {
  problem.value = code.value.trim() ? await useCoupon(code.value) : 'Enter a code.'
  if (!problem.value) emit('close')
}
</script>

<template>
  <ModalDialog title="Discount code" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="use">
      <TextField v-model="code" label="Code" autofocus autocomplete="off" autocapitalize="characters" :error="problem" />
      <UButton type="submit" size="lg">Use it</UButton>
    </form>
  </ModalDialog>
</template>
