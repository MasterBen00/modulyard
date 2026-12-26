<!-- For one short question. A click beside it does not throw away what somebody typed. -->
<script setup lang="ts">
import { ref } from 'vue'
import ModalDialog from '../../../core/ui/ModalDialog.vue'

const open = ref(false)
</script>

<template>
  <UButton color="neutral" variant="outline" @click="open = true">Close the shift</UButton>
  <ModalDialog v-if="open" title="Close the shift?" @close="open = false">
    <p class="text-sm">Nobody can sell with it after that.</p>
    <div class="mt-5 flex justify-end gap-2">
      <UButton color="neutral" variant="outline" @click="open = false">Go on selling</UButton>
      <UButton @click="open = false">Close it</UButton>
    </div>
  </ModalDialog>
</template>
