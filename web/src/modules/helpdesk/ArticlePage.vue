<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { attempt } from '../../core/ui/toast'
import OpenFrame from './OpenFrame.vue'

const { company, id } = useRoute().params as { company: string; id: string }
const base = `/api/open/helpdesk/${encodeURIComponent(company)}/articles/${encodeURIComponent(id)}`
const { data, error } = useQuery({ queryKey: ['help', company, id], queryFn: () => get<{ company: string; title: string; topic: string | null; body: string; form: boolean }>(base), retry: false })
watch(data, (d) => { if (d) document.title = `${d.title}, ${d.company}` }, { immediate: true })
const step = ref<'ask' | 'why' | 'done'>('ask')
const comment = ref('')
async function answer(helpful: boolean) {
  if (await attempt(() => post(`${base}/feedback`, { helpful, comment: comment.value }))) step.value = 'done'
}
</script>

<template>
  <OpenFrame :company="data?.company" :title="data?.title" :home="`/help/${company}`" :error :ready="!!data">
    <article class="panel p-5 leading-relaxed whitespace-pre-wrap break-words sm:p-6">{{ data?.body }}</article>
    <section class="mt-6 text-sm" aria-label="Did this help?">
      <p v-if="step === 'done'" role="status">Thank you for telling us. <RouterLink v-if="data?.form" :to="`/help/${company}`" class="link">Ask us something</RouterLink></p>
      <form v-else-if="step === 'why'" class="space-y-3" @submit.prevent="answer(false)">
        <label class="block font-medium">What was missing?<textarea v-model="comment" class="input mt-1.5 min-h-20 font-normal" maxlength="2000" /></label>
        <UButton type="submit">Send</UButton>
      </form>
      <div v-else class="flex flex-wrap items-center gap-2"><span class="mr-1 font-medium">Did this help?</span><UButton color="neutral" variant="outline" icon="i-lucide-thumbs-up" @click="answer(true)">Yes</UButton><UButton color="neutral" variant="outline" icon="i-lucide-thumbs-down" @click="step = 'why'">No</UButton></div>
    </section>
  </OpenFrame>
</template>
