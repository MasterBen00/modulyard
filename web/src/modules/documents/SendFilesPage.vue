<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'

/** Where somebody without an account sends the files that were asked for. */
interface Asked { company: string; label: string; message: string | null; left: number; endsAt: string }
interface Sending { file: File; state: 'WAITING' | 'SENDING' | 'SENT' | 'FAILED'; problem: string }
const base = `/api/open/files/${encodeURIComponent(useRoute().params.token as string)}`
const asked = ref<Asked | null>(null)
const broken = ref(false)
const name = ref('')
const missing = ref({ name: '', files: '' })
const files = ref<Sending[]>([])
const busy = ref(false)
async function load() {
  asked.value = await get<Asked>(base)
  document.title = `${asked.value.label}, ${asked.value.company}`
}
onMounted(async () => { try { await load() } catch { broken.value = true } })

function choose(event: Event) {
  const input = event.target as HTMLInputElement
  for (const file of input.files ?? []) files.value.push({ file, state: 'WAITING', problem: '' })
  input.value = ''
}
async function sendAll() {
  const waiting = files.value.filter((f) => f.state === 'WAITING' || f.state === 'FAILED')
  missing.value = { name: name.value.trim() ? '' : 'Enter your name.', files: waiting.length ? '' : 'Choose at least one file.' }
  if (missing.value.name || missing.value.files) return
  busy.value = true
  // One after another, so a slow connection finishes some of them.
  for (const f of waiting) {
    f.state = 'SENDING'
    f.problem = ''
    const body = new FormData()
    body.append('file', f.file)
    body.append('name', name.value.trim())
    try { await post(base, body); f.state = 'SENT' } catch (error) { f.state = 'FAILED'; f.problem = error instanceof Error ? error.message : 'This did not work. Try again.' }
  }
  busy.value = false
  try { await load() } catch { /* The list still says what was sent. */ }
}
const WORDS = { WAITING: 'Ready to send', SENDING: 'Sending', SENT: 'Sent', FAILED: 'Not sent' }
// It ends at midnight, so the last day is the one before.
const until = (moment: string) => new Intl.DateTimeFormat('en-GB', { dateStyle: 'long' }).format(new Date(new Date(moment).getTime() - 1000))
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-lg px-4 py-8 sm:py-12">
    <div v-if="broken" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This link does not work</h1><p class="mt-2 text-sm text-quiet">It may have ended or been stopped. Ask the person who sent it for a new one.</p></div>
    <USkeleton v-else-if="!asked" class="h-64 w-full rounded-xl" aria-label="Loading" />
    <form v-else class="panel space-y-5 p-5 sm:p-6" novalidate @submit.prevent="sendAll">
      <div>
        <p class="text-sm text-quiet">{{ asked.company }}</p>
        <h1 class="text-xl font-semibold break-words">{{ asked.label }}</h1>
        <p v-if="asked.message" class="mt-2 text-sm whitespace-pre-line break-words">{{ asked.message }}</p>
        <p class="mt-2 text-sm text-quiet">{{ asked.left ? `You can send ${asked.left === 1 ? '1 file' : `${asked.left} files`} until the end of ${until(asked.endsAt)}.` : 'All the files have arrived. Thank you.' }}</p>
      </div>
      <template v-if="asked.left || files.length">
        <TextField v-model="name" label="Your name" required maxlength="200" autocomplete="name" :error="missing.name" />
        <FormField v-if="asked.left" v-slot="x" label="Files" required :error="missing.files"><input :id="x.id" type="file" multiple class="input" :disabled="busy" :aria-invalid="x.invalid" :aria-describedby="x.describedby" @change="choose" /></FormField>
        <ul v-if="files.length" class="divide-y divide-line text-sm" aria-label="Your files" aria-live="polite">
          <li v-for="(f, i) in files" :key="i" class="flex items-start justify-between gap-3 py-2">
            <div class="min-w-0"><p class="break-words">{{ f.file.name }}</p><p v-if="f.problem" class="text-bad">{{ f.problem }}</p></div>
            <span class="flex shrink-0 items-center gap-2"><span :class="f.state === 'SENT' ? 'text-success' : 'text-quiet'">{{ WORDS[f.state] }}</span><button v-if="!busy && f.state !== 'SENT'" type="button" class="link" @click="files.splice(i, 1)">Remove<span class="sr-only"> {{ f.file.name }}</span></button></span>
          </li>
        </ul>
        <UButton v-if="asked.left" type="submit" :loading="busy">Send</UButton>
      </template>
    </form>
  </main>
</template>
