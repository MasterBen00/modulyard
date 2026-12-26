<!-- One main button on a page, for what people came to do. The rest are quiet. -->
<script setup lang="ts">
import { ref } from 'vue'

const busy = ref(false)
const work = () => { busy.value = true; setTimeout(() => (busy.value = false), 1500) }
</script>

<template>
  <div class="flex flex-wrap items-center gap-2">
    <UButton :loading="busy" @click="work">Save</UButton>
    <UButton color="neutral" variant="outline" icon="i-lucide-download">Download</UButton>
    <UButton color="neutral" variant="ghost" icon="i-lucide-ellipsis" aria-label="More" />
    <UButton color="error" variant="subtle">Delete</UButton>
    <UButton disabled>Not possible now</UButton>
  </div>
</template>
