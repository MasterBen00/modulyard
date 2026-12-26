<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get, post, remove } from '../../core/api'
import { attempt, toast } from '../../core/ui/toast'

/** The page on which residents see the costs of their building: make it, copy it, close it. */
const props = defineProps<{ id: string }>()
const client = useQueryClient()
const path = computed(() => `/api/property/properties/${props.id}/accounts`)
const { data } = useQuery({ queryKey: computed(() => ['side', 'open-accounts', props.id]), queryFn: () => get<{ url: string | null }>(path.value), retry: false })
const again = () => client.invalidateQueries({ queryKey: ['side'] })
async function open() { if (await attempt(() => post(path.value, {}), 'The page is ready')) await again() }
async function stop() {
  if (!window.confirm('Close the page? The address residents have stops working for good.')) return
  if (await attempt(() => remove(path.value), 'The page is closed')) await again()
}
async function copy() { await navigator.clipboard.writeText(data.value!.url!).then(() => toast('Address copied'), () => toast('Copying did not work. Open the page and copy its address.', true)) }
</script>

<template>
  <div v-if="data" class="mt-4 border-t border-line pt-4">
    <h3 class="font-semibold">Open accounts</h3>
    <p class="mt-1 text-quiet">{{ data.url ? 'Everybody with the address sees every shared cost, but not who pays what.' : 'Show residents the costs behind their charges, without an account.' }}</p>
    <div class="mt-2 flex flex-wrap gap-2">
      <template v-if="data.url">
        <UButton size="sm" color="neutral" variant="outline" icon="i-lucide-external-link" :to="data.url" target="_blank">Open</UButton>
        <UButton size="sm" color="neutral" variant="outline" icon="i-lucide-copy" @click="copy">Copy address</UButton>
        <UButton size="sm" color="neutral" variant="ghost" @click="stop">Close page</UButton>
      </template>
      <UButton v-else size="sm" color="neutral" variant="outline" @click="open">Make a page</UButton>
    </div>
  </div>
</template>
