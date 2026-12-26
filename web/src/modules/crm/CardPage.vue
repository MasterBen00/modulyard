<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { post } from '../../core/api'
import { newWith } from '../../core/records/types'
import PageHeader from '../../core/ui/PageHeader.vue'
import PhotoButton from '../../core/ui/PhotoButton.vue'
import { useForm } from '../../core/ui/form'

/** A photo of a business card becomes the start of a lead. */
const router = useRouter()
const { busy, problem, submit } = useForm()
const card = ref<{ values: Record<string, string>; text: string; guessed: boolean }>()
const start = () => router.push(newWith('crm.lead', card.value!.values))
async function read(files: File[]) {
  if (!files[0]) return
  const form = new FormData()
  form.append('file', files[0])
  card.value = undefined
  await submit(async () => { card.value = await post('/api/m/crm/card', form) })
}
const TITLES: Record<string, string> = { name: 'Name', organisation: 'Organisation', jobTitle: 'Job title', email: 'Email', phone: 'Phone', city: 'Town or city' }
</script>

<template>
  <div class="max-w-xl">
    <PageHeader title="Scan a business card" note="Take a photo of the card. You check what was read before a lead is saved. The photo is not kept." />
    <div class="space-y-4 text-sm">
      <PhotoButton :label="card ? 'Another card' : 'Photo of a card'" @photos="read" />
      <p v-if="busy" role="status" class="flex items-center gap-2 text-quiet"><UIcon name="i-lucide-loader-circle" class="size-4 animate-spin" />Reading the card…</p>
      <p v-if="problem" role="alert" class="text-bad">{{ problem }}</p>
      <section v-if="card" aria-label="What the card says" class="space-y-4 rounded-xl border border-line bg-panel p-4">
        <dl class="grid grid-cols-[auto_1fr] gap-x-4 gap-y-1.5"><template v-for="(value, key) in card.values" :key="key"><dt class="text-quiet">{{ TITLES[key] }}</dt><dd class="font-medium break-words">{{ value }}</dd></template></dl>
        <p v-if="card.guessed" class="text-quiet">Without an answer from an AI connection only email, phone and clear names are found. Copy the rest from the words below.</p>
        <details :open="card.guessed"><summary class="cursor-pointer text-quiet">All words of the card</summary><pre class="mt-2 font-sans whitespace-pre-wrap">{{ card.text }}</pre></details>
        <UButton icon="i-lucide-user-plus" @click="start">Start a lead</UButton>
      </section>
    </div>
  </div>
</template>
