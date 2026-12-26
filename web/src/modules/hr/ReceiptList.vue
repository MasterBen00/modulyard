<script setup lang="ts">
import { ref } from 'vue'
import { post, remove } from '../../core/api'
import FileButton from '../../core/ui/FileButton.vue'
import { attempt } from '../../core/ui/toast'
import { useRefresh, type Receipt } from './hr'

const props = defineProps<{ claim: string; receipts: Receipt[]; change?: boolean; error?: string }>()
const refresh = useRefresh()
const busy = ref(false)
const base = `/api/hr/claims/${props.claim}/receipts`
async function add(event: Event) {
  const input = event.target as HTMLInputElement
  busy.value = true
  for (const file of input.files ?? []) {
    const form = new FormData()
    form.append('file', file)
    await attempt(() => post(base, form), `${file.name} added`)
  }
  input.value = ''
  busy.value = false
  await refresh()
}
async function drop(r: Receipt) { if (await attempt(() => remove(`${base}/${r.id}`), 'Removed')) await refresh() }
</script>

<template>
  <section class="panel p-5 text-sm" aria-label="Receipts">
    <div class="flex items-center justify-between gap-2"><h2 class="font-semibold">Receipts</h2><FileButton v-if="change" label="Add receipts" icon="i-lucide-camera" accept="image/jpeg,image/png,image/webp,application/pdf" multiple :busy @change="add" /></div>
    <p v-if="error" role="alert" class="mt-2 text-bad">{{ error }}</p>
    <p v-if="!receipts.length" class="mt-3 text-quiet">{{ change ? 'Add a photo or PDF of each receipt.' : 'No receipts.' }}</p>
    <ul class="mt-3 divide-y divide-line">
      <li v-for="r in receipts" :key="r.id" class="flex items-center gap-3 py-2">
        <UIcon :name="r.contentType === 'application/pdf' ? 'i-lucide-file-text' : 'i-lucide-image'" class="size-4 shrink-0 text-quiet" />
        <a :href="`${base}/${r.id}`" target="_blank" class="link min-w-0 flex-1 break-words">{{ r.name }}</a>
        <UButton v-if="change" color="neutral" variant="ghost" icon="i-lucide-trash-2" :aria-label="`Remove ${r.name}`" @click="drop(r)" />
      </li>
    </ul>
  </section>
</template>
