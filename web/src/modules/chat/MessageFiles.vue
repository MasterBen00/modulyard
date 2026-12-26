<script setup lang="ts">
import { onBeforeUnmount, reactive } from 'vue'
import { send } from '../../core/api'
import { attempt } from '../../core/ui/toast'
import { api, length, size, type Attached } from './chat'

defineProps<{ files: Attached[] }>()
const address = (f: Attached, preview = false) => `${api}/files/${f.id}${preview ? '?preview=true' : ''}`
/** Voice notes are fetched whole, so the browser can jump around in them. */
const sounds = reactive<Record<string, string>>({})
const loading = reactive<Record<string, boolean>>({})
async function play(f: Attached) {
  loading[f.id] = true
  await attempt(async () => (sounds[f.id] = URL.createObjectURL(await (await send('GET', address(f, true))).blob())))
  loading[f.id] = false
}
onBeforeUnmount(() => Object.values(sounds).forEach((s) => URL.revokeObjectURL(s)))
const label = (f: Attached) => (f.seconds ? `Voice note, ${length(f.seconds)}` : f.name)
</script>

<template>
  <div class="mt-1.5 flex flex-wrap items-start gap-2">
    <template v-for="f in files" :key="f.id">
      <a v-if="f.look === 'IMAGE'" :href="address(f, true)" target="_blank" class="block overflow-hidden rounded-lg border border-line bg-raised/50" :aria-label="`Open picture ${f.name}`"><img :src="address(f, true)" :alt="f.name" loading="lazy" class="h-44 max-w-full min-w-24 object-contain" /></a>
      <template v-else-if="f.look === 'VOICE'">
        <audio v-if="sounds[f.id]" :src="sounds[f.id]" controls autoplay class="h-10 w-72 max-w-full" :aria-label="label(f)" />
        <UButton v-else color="neutral" variant="outline" icon="i-lucide-play" :loading="loading[f.id]" :aria-label="`Play ${label(f)}`" @click="play(f)">{{ label(f) }}</UButton>
      </template>
      <span v-else class="flex max-w-full items-center gap-2.5 rounded-lg border border-line bg-panel py-1.5 pr-1.5 pl-3 text-sm">
        <UIcon :name="f.look === 'PDF' ? 'i-lucide-file-text' : 'i-lucide-file'" class="size-4 shrink-0 text-quiet" />
        <span class="min-w-0"><a v-if="f.look === 'PDF'" :href="address(f, true)" target="_blank" class="link block truncate">{{ f.name }}</a><span v-else class="block truncate font-medium">{{ f.name }}</span><span class="block text-xs text-quiet">{{ size(f.size) }}</span></span>
        <UButton color="neutral" variant="ghost" size="sm" icon="i-lucide-download" external :to="address(f)" :aria-label="`Download ${f.name}`" />
      </span>
    </template>
  </div>
</template>
