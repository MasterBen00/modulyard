<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get, post, remove } from '../../core/api'
import type { Rec } from '../../core/records/types'
import { attempt, toast } from '../../core/ui/toast'

/** The page for the client: make it, send it, close it. */
const props = defineProps<{ record: Rec }>()
interface Link { url: string | null; email: string | null; tasks: number; asked: number }
const client = useQueryClient()
const key = computed(() => ['side', 'project-client', props.record.id, props.record.version])
const { data } = useQuery({ queryKey: key, queryFn: () => get<Link>(`/api/projects/${props.record.id}/client`), retry: false })
const again = () => client.invalidateQueries({ queryKey: ['side'] })
async function share(email: boolean) { if (await attempt(() => post(`/api/projects/${props.record.id}/client`, { email }), email ? 'The email is on its way' : 'The page is ready')) await again() }
async function stop() {
  if (!window.confirm('Close the page? The address the client has stops working for good.')) return
  if (await attempt(() => remove(`/api/projects/${props.record.id}/client`), 'The page is closed')) await again()
}
async function copy() { await navigator.clipboard.writeText(data.value!.url!).then(() => toast('Address copied'), () => toast('Copying did not work. Open the page and copy its address.', true)) }
</script>

<template>
  <section v-if="data" class="panel space-y-3 p-4 text-sm" aria-label="Page for the client">
    <h2 class="font-semibold">Page for the client</h2>
    <template v-if="data.url">
      <p class="text-quiet">Shows {{ data.tasks }} {{ data.tasks === 1 ? 'task' : 'tasks' }}<template v-if="data.asked">, {{ data.asked }} waiting for an answer</template>. Tick "The client sees it" on a task to add it.</p>
      <div class="flex flex-wrap gap-2">
        <UButton size="sm" color="neutral" variant="outline" icon="i-lucide-external-link" :to="data.url" target="_blank">Open</UButton>
        <UButton size="sm" color="neutral" variant="outline" icon="i-lucide-copy" @click="copy">Copy address</UButton>
        <UButton v-if="data.email" size="sm" color="neutral" variant="outline" icon="i-lucide-mail" @click="share(true)">Send by email</UButton>
        <UButton size="sm" color="neutral" variant="ghost" @click="stop">Close page</UButton>
      </div>
    </template>
    <template v-else>
      <p class="text-quiet">The client can follow the tasks you choose, get files and approve work, without an account.</p>
      <UButton size="sm" color="neutral" variant="outline" @click="share(false)">Make a page</UButton>
    </template>
  </section>
</template>
