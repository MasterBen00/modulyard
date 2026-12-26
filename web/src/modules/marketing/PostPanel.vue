<script setup lang="ts">
import { computed } from 'vue'
import type { Rec } from '../../core/records/types'
import { toast } from '../../core/ui/toast'

/** The words for each network, ready to copy. */
const props = defineProps<{ record: Rec }>()
const names: Record<string, string> = { FACEBOOK: 'Facebook', INSTAGRAM: 'Instagram', LINKEDIN: 'LinkedIn', X: 'X', TIKTOK: 'TikTok', YOUTUBE: 'YouTube', WHATSAPP: 'WhatsApp', OTHER: 'Another network' }
const places = computed(() => ((props.record.values.places ?? []) as { id: string; network: string; text: string | null; address: string | null }[]).map((p) => ({ ...p, words: p.text ?? (props.record.values.text as string) })))
async function copy(name: string, words: string) { await navigator.clipboard.writeText(words).then(() => toast(`Text for ${name} copied`), () => toast('Copying did not work. Select the text and copy it.', true)) }
</script>

<template>
  <section class="panel p-4 text-sm" aria-label="Ready to post">
    <h2 class="font-semibold">Ready to post</h2>
    <ul class="mt-2 divide-y divide-line">
      <li v-for="p in places" :key="p.id" class="py-3 last:pb-0">
        <div class="flex items-center justify-between gap-2"><h3 class="font-medium">{{ names[p.network] }}</h3><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-copy" :aria-label="`Copy the text for ${names[p.network]}`" @click="copy(names[p.network]!, p.words)">Copy</UButton></div>
        <p class="mt-1 whitespace-pre-wrap break-words">{{ p.words }}</p>
        <p class="mt-1 text-quiet">{{ [...p.words].length }} characters<template v-if="p.address">, <a class="link" :href="p.address" target="_blank" rel="noopener noreferrer">see the post</a></template></p>
      </li>
    </ul>
  </section>
</template>
