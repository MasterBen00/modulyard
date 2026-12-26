<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get, post, remove } from '../../core/api'
import { can } from '../../core/session'
import { attempt } from '../../core/ui/toast'
import { api } from './documents'

/** The email address of a folder: files that are sent to it arrive here. */
const props = defineProps<{ id: string }>()
const client = useQueryClient()
const road = computed(() => `${api}/folders/${props.id}/mail`)
const { data } = useQuery({ queryKey: computed(() => ['documents', 'mail', props.id]), queryFn: () => get<{ mailbox: boolean; address: string | null; code: string | null; person: string | null }>(road.value), retry: false })
const refresh = () => client.invalidateQueries({ queryKey: ['documents', 'mail'] })
const make = async () => { if (await attempt(() => post(road.value), data.value?.code ? 'The old address no longer works' : 'Address made')) await refresh() }
const stop = async () => { if (await attempt(() => remove(road.value), 'The address no longer works')) await refresh() }
const copy = () => attempt(() => navigator.clipboard.writeText(data.value!.address!), 'Copied')
</script>

<template>
  <section v-if="data && (data.mailbox || can('platform.connections.manage'))" class="panel p-4 text-sm" aria-label="Files by email">
    <h2 class="mb-1 font-semibold">Files by email</h2>
    <p v-if="!data.mailbox" class="text-quiet">Files sent by email, or by a scanner that sends email, can arrive in this folder. <RouterLink to="/settings/mailboxes" class="link">Connect a mailbox</RouterLink> for documents first.</p>
    <template v-else-if="data.address">
      <p class="text-quiet">Files sent to this address arrive in this folder, added as {{ data.person }}. Anybody who knows it can send.</p>
      <div class="mt-2 flex gap-2"><input class="input min-w-0" readonly :value="data.address" aria-label="Email address of this folder" @focus="($event.target as HTMLInputElement).select()" /><UButton color="neutral" variant="outline" icon="i-lucide-copy" aria-label="Copy the address" @click="copy" /></div>
      <p class="mt-2 text-quiet">If your mail service knows no plus sign, write [{{ data.code }}] in the subject.</p>
      <p class="mt-2 flex gap-4"><button type="button" class="link" @click="make">New address</button><button type="button" class="link" @click="stop">Stop</button></p>
    </template>
    <template v-else><p class="mb-2 text-quiet">Give this folder an address, and files sent to it arrive here.</p><UButton size="sm" color="neutral" variant="outline" @click="make">Make an address</UButton></template>
  </section>
</template>
