<script setup lang="ts">
import ExceptionQueue from '../platform/ExceptionQueue.vue'
</script>

<template>
  <ExceptionQueue title="Billing exceptions" keys="subscriptions.billing_due,subscriptions.billing_owed,subscriptions.billing_waiting" />
</template>
