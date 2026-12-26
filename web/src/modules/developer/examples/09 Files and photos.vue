<!-- Photos are made smaller on the device before they are sent. -->
<script setup lang="ts">
import { ref } from 'vue'
import FileButton from '../../../core/ui/FileButton.vue'
import PhotoButton from '../../../core/ui/PhotoButton.vue'

const names = ref<string[]>([])
const add = (files: Iterable<File>) => names.value.push(...[...files].map((f) => f.name))
</script>

<template>
  <div class="flex flex-wrap items-center gap-2">
    <FileButton label="Choose files" multiple @change="add(($event.target as HTMLInputElement).files ?? [])" />
    <PhotoButton label="Take a photo" @photos="add" />
    <span class="text-sm text-quiet">{{ names.join(', ') || 'Nothing chosen' }}</span>
  </div>
</template>
