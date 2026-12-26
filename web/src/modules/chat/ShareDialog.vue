<script setup lang="ts">
import { ref } from 'vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import type { Chosen } from './chat'
import RecordChoice from './RecordChoice.vue'

const emit = defineEmits<{ close: []; chosen: [record: Chosen] }>()
const record = ref<Chosen | null>(null)
</script>

<template>
  <ModalDialog title="Share a record" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="record && emit('chosen', record)">
      <RecordChoice v-model="record" />
      <p class="text-sm text-quiet">Each reader sees it only when their own rights allow it. Sharing gives nobody access.</p>
      <UButton type="submit" :disabled="!record">Add to message</UButton>
    </form>
  </ModalDialog>
</template>
