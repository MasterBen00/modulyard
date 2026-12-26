<script setup lang="ts">
import { useRoute } from 'vue-router'
import AskForm from './AskForm.vue'

const code = useRoute().params.code as string
</script>

<template><main class="mx-auto min-h-dvh w-full max-w-lg px-4 py-8 sm:py-14"><AskForm outside :base="`/api/open/projects/ask/${encodeURIComponent(code)}`" /></main></template>
