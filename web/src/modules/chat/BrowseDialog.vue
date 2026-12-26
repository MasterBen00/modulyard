<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { attempt } from '../../core/ui/toast'
import { api, icons, useRefresh, type Found } from './chat'

const emit = defineEmits<{ close: [] }>()
const router = useRouter()
const refresh = useRefresh()
const search = ref('')
const { data } = useQuery({ queryKey: computed(() => ['chat', 'browse', search.value]), queryFn: () => get<Found[]>(`${api}/browse?search=${encodeURIComponent(search.value)}`), placeholderData: (old: Found[] | undefined) => old })
async function join(id: string) {
  if (!(await attempt(() => post(`${api}/channels/${id}/join`)))) return
  await refresh()
  await open(id)
}
async function open(id: string) {
  emit('close')
  await router.push(`/chat/${id}`)
}
</script>

<template>
  <ModalDialog title="Browse channels" @close="emit('close')">
    <TextField v-model="search" label="Find a channel" placeholder="Name or topic" />
    <p v-if="data && !data.length" class="mt-4 text-sm text-quiet">{{ search ? 'No other public channel matches this.' : 'You are in every public channel.' }}</p>
    <ul class="mt-3 divide-y divide-line text-sm">
      <li v-for="c in data" :key="c.id" class="flex items-center gap-3 py-2.5">
        <UIcon :name="icons[c.kind]" class="size-4 shrink-0 text-quiet" />
        <span class="min-w-0 flex-1"><button type="button" class="link block max-w-full truncate" @click="open(c.id)">{{ c.name }}</button><span class="block truncate text-quiet">{{ c.archived ? 'Archived · ' : '' }}{{ c.people }} {{ c.people === 1 ? 'person' : 'people' }}{{ c.topic ? ` · ${c.topic}` : '' }}</span></span>
        <UButton v-if="!c.archived" size="sm" color="neutral" variant="outline" :aria-label="`Join ${c.name}`" @click="join(c.id)">Join</UButton>
      </li>
    </ul>
  </ModalDialog>
</template>
