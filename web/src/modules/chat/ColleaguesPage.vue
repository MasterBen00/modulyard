<script setup lang="ts">
import { keepPreviousData, useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { me } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'
import { api } from './chat'

interface Colleague { id: string; name: string; chats: boolean; facts: { job: string | null; team: string | null; place: string | null; phone: string | null; email: string | null } | null }
const router = useRouter()
const search = ref('')
const { data, error } = useQuery({ queryKey: computed(() => ['colleagues', search.value.trim()]), queryFn: () => get<Colleague[]>(`/api/news/colleagues?search=${encodeURIComponent(search.value.trim())}`), placeholderData: keepPreviousData })
const about = (c: Colleague) => [c.facts?.job, c.facts?.team, c.facts?.place].filter(Boolean).join(', ')
const write = (c: Colleague) => attempt(async () => { await router.push(`/chat/${(await post<{ id: string }>(`${api}/direct`, { people: [c.id] })).id}`) })
</script>

<template>
  <PageHeader title="Colleagues" />
  <UInput v-model="search" type="search" icon="i-lucide-search" placeholder="Search by name, job or team" aria-label="Search colleagues" class="mb-4 w-full max-w-md" />
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-72 rounded-xl" aria-label="Loading" />
  <UEmpty v-else-if="!data.length" icon="i-lucide-users" title="Nobody found" description="Try another word." />
  <ul v-else class="grid gap-3 sm:grid-cols-2 xl:grid-cols-3">
    <li v-for="c in data" :key="c.id" class="panel flex items-start gap-3 p-4 text-sm">
      <UAvatar :alt="c.name" size="lg" />
      <div class="min-w-0 flex-1">
        <p class="truncate font-semibold">{{ c.name }}</p>
        <p v-if="about(c)" class="break-words text-quiet">{{ about(c) }}</p>
        <p v-if="c.facts?.phone"><a :href="`tel:${c.facts.phone}`" class="link">{{ c.facts.phone }}</a></p>
        <p v-if="c.facts?.email" class="truncate"><a :href="`mailto:${c.facts.email}`" class="link">{{ c.facts.email }}</a></p>
      </div>
      <UButton v-if="c.chats && c.id !== me?.userId" size="sm" color="neutral" variant="outline" icon="i-lucide-message-circle" :aria-label="`Write to ${c.name}`" @click="write(c)" />
    </li>
  </ul>
</template>
