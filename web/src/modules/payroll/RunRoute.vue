<script setup lang="ts">
import { useRoute } from 'vue-router'
import RecordRoute from '../../core/records/RecordRoute.vue'
import RunPage from './RunPage.vue'

const route = useRoute()
</script>

<template>
  <RecordRoute v-if="route.params.id === 'new'" />
  <RunPage v-else :id="(route.params.id as string)" :key="(route.params.id as string)" />
</template>
