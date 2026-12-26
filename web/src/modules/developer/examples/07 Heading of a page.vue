<!-- Starts every page. Buttons go on the right, and below the title on a phone. -->
<script setup lang="ts">
import PageHeader from '../../../core/ui/PageHeader.vue'
</script>

<template>
  <PageHeader title="Repair of a camera" note="Came in this morning" :back="{ to: '/developer/parts', title: 'Repairs' }">
    <template #beside><UBadge color="warning" variant="subtle">Waiting for a part</UBadge></template>
    <UButton color="neutral" variant="outline">Print</UButton>
    <UButton>Finish</UButton>
  </PageHeader>
</template>
