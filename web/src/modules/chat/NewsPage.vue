<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { get, post } from '../../core/api'
import { formatMoment } from '../../core/format'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import { attempt } from '../../core/ui/toast'

interface Story { id: string; title: string; text: string; outAt: string; writer: string | null; confirm: boolean; read: boolean; confirmedAt: string | null }
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['news'], queryFn: () => get<Story[]>('/api/news') })
// What was new on opening stays marked as new until the page is opened again.
const fresh = ref(new Set<string>())
watch(data, (stories) => {
  const unread = stories?.filter((s) => !s.read) ?? []
  if (!unread.length) return
  unread.forEach((s) => fresh.value.add(s.id))
  void post('/api/news/read').catch(() => undefined)
}, { immediate: true })
const busy = ref('')
async function confirm(story: Story) {
  busy.value = story.id
  await attempt(() => post(`/api/news/${story.id}/confirm`), 'Thank you, you confirmed it')
  busy.value = ''
  await client.invalidateQueries({ queryKey: ['news'] })
}
</script>

<template>
  <PageHeader title="News"><UButton v-if="can('chat.news.create')" to="/r/chat.news/new" icon="i-lucide-plus">Write news</UButton></PageHeader>
  <p v-if="error" role="alert" class="panel p-5 text-bad">{{ error.message }}</p>
  <USkeleton v-else-if="!data" class="h-72 rounded-xl" aria-label="Loading" />
  <UEmpty v-else-if="!data.length" icon="i-lucide-newspaper" title="No news" description="News for everybody in the company appears here." />
  <div v-else class="grid max-w-3xl gap-4">
    <article v-for="s in data" :key="s.id" class="panel p-5" :aria-label="s.title">
      <div class="flex items-start justify-between gap-3"><h2 class="min-w-0 text-lg font-semibold break-words">{{ s.title }}</h2><UBadge v-if="fresh.has(s.id)" variant="subtle" class="shrink-0 rounded-full">New</UBadge></div>
      <p class="text-sm text-quiet">{{ s.writer ? `${s.writer}, ` : '' }}{{ formatMoment(s.outAt) }}</p>
      <p class="mt-4 leading-relaxed break-words whitespace-pre-line">{{ s.text }}</p>
      <p v-if="s.confirmedAt" class="mt-4 flex items-center gap-2 text-sm text-quiet"><UIcon name="i-lucide-circle-check" class="size-4 text-success" />You confirmed this {{ formatMoment(s.confirmedAt) }}</p>
      <UButton v-else-if="s.confirm" class="mt-4" icon="i-lucide-check" :loading="busy === s.id" @click="confirm(s)">I read this</UButton>
    </article>
  </div>
</template>
