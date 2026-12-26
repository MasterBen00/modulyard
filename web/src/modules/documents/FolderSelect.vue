<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { foldersQuery, treeOf } from './documents'

/** Folders the person may add to. */
defineProps<{ id?: string; invalid?: boolean; describedby?: string }>()
const model = defineModel<string>({ required: true })
const { data } = useQuery(foldersQuery)
const tree = computed(() => treeOf(data.value ?? []))
</script>

<template>
  <select :id v-model="model" class="input" :aria-invalid="invalid" :aria-describedby="describedby">
    <option value="" disabled>{{ data && !tree.some((t) => t.folder.level > 1) ? 'You have no folder you can add to' : 'Choose a folder' }}</option>
    <option v-for="t in tree" :key="t.folder.id" :value="t.folder.id" :disabled="t.folder.level < 2">{{ '\u00a0\u00a0\u00a0'.repeat(t.depth) }}{{ t.folder.name }}</option>
  </select>
</template>
