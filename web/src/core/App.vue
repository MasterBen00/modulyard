<script setup lang="ts">
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import AppShell from './AppShell.vue'
import OpenLayout from './OpenLayout.vue'
import { me } from './session'
import ToastList from './ui/ToastList.vue'

const route = useRoute()
const inside = computed(() => !!me.value && !route.meta.open)
</script>

<template>
  <UApp :toaster="{ position: 'bottom-right' }">
    <ToastList><RouterView v-if="route.meta.open === 'page' || (inside && route.meta.full)" /><AppShell v-else-if="inside" /><OpenLayout v-else /></ToastList>
  </UApp>
</template>
