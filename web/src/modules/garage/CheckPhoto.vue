<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { get } from '../../core/api'

/** A photo of a line, small. A click shows it large. */
const props = defineProps<{ check: string; photo: string }>()
defineEmits<{ remove: [] }>()
const { data } = useQuery({ queryKey: ['garage', 'photo', props.photo], queryFn: () => get<{ file: string }>(`/api/garage/checks/${props.check}/photos/${props.photo}`), staleTime: Infinity })
</script>

<template>
  <span class="relative inline-block size-20 overflow-hidden rounded-md border border-line bg-canvas"><a v-if="data" :href="`/api/files/${data.file}?preview=true`" target="_blank" rel="noopener"><img :src="`/api/files/${data.file}?preview=true`" alt="Photo of this line" class="size-full object-cover" loading="lazy"></a><button v-if="$attrs.onRemove" type="button" class="absolute top-0.5 right-0.5 flex size-7 items-center justify-center rounded-full bg-panel" aria-label="Take the photo away" @click="$emit('remove')"><UIcon name="i-lucide-x" /></button></span>
</template>
