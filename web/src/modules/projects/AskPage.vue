<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { get } from '../../core/api'
import PageHeader from '../../core/ui/PageHeader.vue'
import AskForm from './AskForm.vue'

const route = useRoute()
const id = computed(() => route.params.id as string | undefined)
const { data, error } = useQuery({ queryKey: ['ask', 'forms'], queryFn: () => get<{ id: string; name: string; intro: string | null }[]>('/api/projects/ask') })
</script>

<template>
  <div v-if="id" class="mx-auto max-w-lg"><RouterLink to="/projects/ask" class="mb-4 inline-flex items-center gap-1.5 text-sm text-quiet"><UIcon name="i-lucide-arrow-left" class="size-4" />All forms</RouterLink><AskForm :key="id" :base="`/api/projects/ask/${id}`" /></div>
  <template v-else>
    <PageHeader title="Ask for something" />
    <p v-if="error" role="alert" class="text-sm text-bad">{{ error.message }}</p>
    <USkeleton v-else-if="!data" class="h-40 w-full rounded-xl" aria-label="Loading" />
    <p v-else-if="!data.length" class="panel p-6 text-sm text-quiet">There are no forms yet. They are made under Request forms, and each one makes tasks in a project.</p>
    <ul v-else class="grid gap-3 sm:grid-cols-2 xl:grid-cols-3">
      <li v-for="f in data" :key="f.id"><RouterLink :to="`/projects/ask/${f.id}`" class="panel block h-full p-4 hover:border-edge"><span class="font-medium break-words">{{ f.name }}</span><span v-if="f.intro" class="mt-1 line-clamp-3 text-sm break-words text-quiet">{{ f.intro }}</span></RouterLink></li>
    </ul>
  </template>
</template>
