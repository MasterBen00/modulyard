<script setup lang="ts">
import { useRoute } from 'vue-router'
import StructurePage from './StructurePage.vue'

const route = useRoute()
</script>

<template><StructurePage :id="route.params.id === 'new' ? null : (route.params.id as string)" :key="(route.params.id as string)" /></template>
