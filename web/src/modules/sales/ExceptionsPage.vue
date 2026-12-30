<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import ExceptionQueue from '../platform/ExceptionQueue.vue'

const route = useRoute()
const keys = computed(() => route.query.area === 'stock' ? 'inventory.short_picks' : 'sales.held,sales.late,inventory.short_picks,sales.not_billed')
</script>

<template>
  <ExceptionQueue :title="route.query.area === 'stock' ? 'Warehouse exceptions' : 'Order exceptions'" :keys />
</template>
