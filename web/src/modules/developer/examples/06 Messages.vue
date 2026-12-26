<!-- A toast says that something worked. What people must still know stays on the page. -->
<script setup lang="ts">
import { attempt, toast } from '../../../core/ui/toast'

const fails = () => attempt(() => Promise.reject(new Error('The printer is not answering.')))
</script>

<template>
  <div class="space-y-3">
    <div class="flex flex-wrap gap-2">
      <UButton color="neutral" variant="outline" @click="toast('Saved')">Good news</UButton>
      <UButton color="neutral" variant="outline" @click="fails">A problem</UButton>
    </div>
    <UAlert color="warning" variant="subtle" icon="i-lucide-triangle-alert" title="Two items have no price" description="They cannot be sold until they have one." />
    <UAlert color="error" variant="subtle" icon="i-lucide-circle-alert" title="The last backup failed" />
    <UAlert color="success" variant="subtle" icon="i-lucide-circle-check" title="Everything is sent" />
  </div>
</template>
