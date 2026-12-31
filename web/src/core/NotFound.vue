<script setup lang="ts">
import { usePageTitle } from './ui/title'

usePageTitle(() => 'Page not found')
</script>

<template>
  <UEmpty :as="{ title: 'h1' }" icon="i-lucide-compass" title="Page not found" description="Check the address, or go back to the start." :actions="[{ label: 'Go to the start', to: '/' }]" class="mx-auto max-w-xl" />
</template>
