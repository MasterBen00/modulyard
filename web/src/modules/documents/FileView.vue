<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { api, iconFor, lookOf, type State, type Version } from './documents'

/** Shows one version. Text is always shown as plain letters, so a web page inside a file does nothing here. */
const props = defineProps<{ version: Version; tall?: boolean }>()
const look = computed(() => lookOf(props.version))
const source = computed(() => `${api}/versions/${props.version.id}/preview`)
const text = useQuery({ queryKey: computed(() => ['documents', 'text', props.version.id, props.version.textState]), queryFn: () => get<{ state: State; text: string }>(`${api}/versions/${props.version.id}/text`), enabled: computed(() => look.value === 'TEXT') })
const height = computed(() => (props.tall ? 'h-[75dvh]' : 'h-64'))
</script>

<template>
  <iframe v-if="look === 'PDF'" :src="source" :title="`Preview of ${version.fileName}`" class="w-full rounded-lg border border-line bg-white" :class="height" />
  <div v-else-if="look === 'IMAGE'" class="grid place-items-center overflow-hidden rounded-lg border border-line bg-raised/50" :class="height"><img :src="source" :alt="version.fileName" class="max-h-full max-w-full object-contain" /></div>
  <template v-else-if="look === 'TEXT'">
    <USkeleton v-if="!text.data.value" :class="height" aria-label="Loading" />
    <pre v-else-if="text.data.value.state === 'READY'" class="overflow-auto rounded-lg border border-line bg-raised/50 p-3 font-sans text-sm break-words whitespace-pre-wrap" :class="height" tabindex="0" :aria-label="`Text of ${version.fileName}`">{{ text.data.value.text || 'This file has no text.' }}</pre>
    <p v-else class="grid place-items-center rounded-lg border border-line bg-raised/50 p-4 text-center text-sm text-quiet" :class="height">{{ text.data.value.state === 'WAITING' ? 'The text is being read…' : 'The text of this file could not be read.' }}</p>
  </template>
  <div v-else class="grid place-items-center rounded-lg border border-line bg-raised/50 p-4 text-center text-sm text-quiet" :class="height">
    <div><UIcon :name="iconFor(version.kind)" class="mx-auto mb-2 block size-8" />{{ look === 'WAITING' ? 'The preview is being made…' : look === 'FAILED' ? 'No preview could be made. Download the file to see it.' : 'There is no preview for this kind of file. Download it to see it.' }}</div>
  </div>
</template>
