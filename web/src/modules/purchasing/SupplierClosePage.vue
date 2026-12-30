<script setup lang="ts">
import ExceptionQueue from '../platform/ExceptionQueue.vue'
</script>

<template>
  <ExceptionQueue title="Supplier follow-up" keys="purchasing.held_bills,purchasing.awaiting_credit,purchasing.unused_credit" />
</template>
