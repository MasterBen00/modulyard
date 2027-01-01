<script setup lang="ts">
import PageHeader from './PageHeader.vue'

/** For a page that has nothing to show, such as one with a wrong address. It keeps a heading, so everybody knows where they are. */
defineProps<{ text: string; back?: { to: string; title: string } }>()
</script>

<template>
  <div>
    <PageHeader title="This page did not open" :back />
    <p role="alert" class="text-bad">{{ text }}</p>
  </div>
</template>
