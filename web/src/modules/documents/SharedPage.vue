<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { download, post, send } from '../../core/api'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt } from '../../core/ui/toast'
import { sizeText } from './documents'

/** What somebody without an account sees behind a shared link. */
interface Shown { company: string; needsPassword: boolean; name: string; fileName: string; look: 'PDF' | 'IMAGE' | 'NONE'; size: number; endsAt: string; mayDownload: boolean }
const base = `/api/open/documents/${encodeURIComponent(useRoute().params.token as string)}`
const shown = ref<Shown | null>(null)
const problem = ref('')
const password = ref('')
const preview = ref('')
const form = useForm()
const key = () => (password.value ? { password: password.value } : {})

async function open() {
  shown.value = await post<Shown>(base, key())
  document.title = shown.value.name ? `${shown.value.name}, ${shown.value.company}` : shown.value.company
  if (!shown.value.needsPassword && shown.value.look !== 'NONE') {
    // Fetched here, so the password never has to be part of an address.
    try { preview.value = URL.createObjectURL(await (await send('POST', `${base}/file`, { ...key(), preview: true })).blob()) } catch { /* The download still works. */ }
  }
}
const unlock = () => form.submit(open)
const save = () => attempt(() => download('POST', `${base}/file`, key(), shown.value!.fileName))
onMounted(async () => { try { await open() } catch (error) { problem.value = error instanceof Error ? error.message : 'Something went wrong.' } })
onBeforeUnmount(() => { if (preview.value) URL.revokeObjectURL(preview.value) })
const until = (moment: string) => new Intl.DateTimeFormat('en-GB', { dateStyle: 'long', timeStyle: 'short' }).format(new Date(moment))
</script>

<template>
  <main class="mx-auto min-h-dvh w-full px-4 py-8 sm:py-12" :class="preview ? 'max-w-4xl' : 'max-w-lg'">
    <div v-if="problem" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This link does not work</h1><p class="mt-2 text-sm text-quiet">It may have ended or been stopped. Ask the person who sent it for a new one.</p></div>
    <USkeleton v-else-if="!shown" class="h-64 w-full rounded-xl" aria-label="Loading" />
    <form v-else-if="shown.needsPassword" class="panel space-y-4 p-5 sm:p-6" novalidate @submit.prevent="unlock">
      <div><p class="text-sm text-quiet">{{ shown.company }}</p><h1 class="text-xl font-semibold">Shared document</h1><p class="mt-1 text-sm text-quiet">Enter the password you were given.</p></div>
      <TextField v-model="password" label="Password" type="password" required autocomplete="off" maxlength="200" :error="form.fields.value.password ?? form.problem.value" />
      <UButton type="submit" :loading="form.busy.value" :disabled="!password">Open</UButton>
    </form>
    <template v-else>
      <header class="mb-6 flex flex-wrap items-end justify-between gap-4">
        <div class="min-w-0"><p class="text-sm text-quiet">{{ shown.company }}</p><h1 class="text-2xl font-semibold tracking-tight break-words">{{ shown.name }}</h1><p class="mt-1 text-sm break-words text-quiet">{{ shown.fileName }}, {{ sizeText(shown.size) }}. This link works until {{ until(shown.endsAt) }}.</p></div>
        <UButton v-if="shown.mayDownload" icon="i-lucide-download" @click="save">Download</UButton><p v-else class="text-sm text-quiet">Only to look at</p>
      </header>
      <iframe v-if="preview && shown.look === 'PDF'" :src="shown.mayDownload ? preview : `${preview}#toolbar=0`" :title="`Preview of ${shown.fileName}`" class="panel h-[75dvh] w-full bg-white" />
      <img v-else-if="preview" :src="preview" :alt="shown.fileName" class="panel mx-auto max-h-[75dvh] max-w-full object-contain" />
    </template>
  </main>
</template>
