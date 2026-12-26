<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate } from 'vue-router'
import { get, post } from '../../core/api'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'

const props = defineProps<{ id: string; email: string | null; last: string | null; refresh: () => Promise<unknown> }>()
const desk = `/api/m/helpdesk/tickets/${props.id}`
const mode = ref<'reply' | 'note'>('reply')
const text = ref('')
const then = ref('WAITING')
const form = useForm()
const area = ref<HTMLTextAreaElement>()
// The last message this person had seen when they began to write, so a newer one is noticed.
const seen = ref<string | null>(null)
watch(text, (now, before) => { if (now && !before) seen.value = props.last })

const handy = useQuery({ queryKey: ['ticket', props.id, 'handy'], queryFn: () => get<{ replies: { id: string; name: string; text: string }[]; articles: { id: string; title: string; address: string }[] }>(`${desk}/handy`) })
const others = useQuery({ queryKey: ['ticket-here', props.id], queryFn: () => post<{ name: string; writing: boolean }[]>(`${desk}/here`, { writing: !!text.value.trim() }), refetchInterval: 8_000 })
// The others hear at once that someone has begun, not eight seconds later.
watch(() => !!text.value.trim(), () => void others.refetch())
const writing = computed(() => (others.data.value ?? []).filter((p) => p.writing).map((p) => p.name))
const looking = computed(() => (others.data.value ?? []).filter((p) => !p.writing).map((p) => p.name))

async function insert(event: Event) {
  const select = event.target as HTMLSelectElement
  const added = select.value
  select.value = ''
  const at = area.value?.selectionStart ?? text.value.length
  text.value = text.value.slice(0, at) + added + text.value.slice(area.value?.selectionEnd ?? at)
  await nextTick()
  area.value?.focus()
  area.value?.setSelectionRange(at + added.length, at + added.length)
}
async function send() {
  let to: string | undefined
  const note = mode.value === 'note'
  const worked = await form.submit(async () => {
    if (note) await post(`${desk}/note`, { text: text.value })
    else to = (await post<{ sentTo?: string }>(`${desk}/reply`, { text: text.value, then: then.value, after: seen.value })).sentTo
  })
  if (worked) { text.value = ''; toast(note ? 'Note saved' : to ? `Sent to ${to}` : 'Answer saved') }
  await props.refresh()
  if (worked) void handy.refetch()
  // What is new is on the page now, so sending again is a choice.
  else seen.value = props.last
}
const mayLeave = () => !text.value.trim() || window.confirm('Leave without sending what you wrote?')
onBeforeRouteLeave(mayLeave)
onBeforeRouteUpdate(mayLeave)
const warn = (event: BeforeUnloadEvent) => { if (text.value.trim()) event.preventDefault() }
onMounted(() => addEventListener('beforeunload', warn))
onBeforeUnmount(() => removeEventListener('beforeunload', warn))
</script>

<template>
  <form class="panel overflow-hidden" novalidate aria-label="Write" @submit.prevent="send">
    <div class="flex border-b border-line px-3" role="group" aria-label="Who reads it">
      <button v-for="m in (['reply', 'note'] as const)" :key="m" type="button" :aria-pressed="mode === m" class="-mb-px flex items-center gap-1.5 border-b-2 px-3 py-3 text-sm" :class="mode === m ? 'border-brand font-medium text-brand' : 'border-transparent text-quiet hover:text-ink'" @click="mode = m"><UIcon :name="m === 'reply' ? 'i-lucide-reply' : 'i-lucide-lock'" class="size-4" />{{ m === 'reply' ? 'Answer the customer' : 'Private note' }}</button>
    </div>
    <div class="space-y-3 p-4" :class="mode === 'note' && 'bg-warning/10'">
      <p v-if="writing.length" role="status" class="flex items-start gap-2 rounded-lg border border-warning/40 bg-warning/10 px-3 py-2 text-sm"><UIcon name="i-lucide-triangle-alert" class="mt-0.5 size-4 shrink-0 text-warning" />{{ writing.join(', ') }} {{ writing.length > 1 ? 'are' : 'is' }} writing an answer now.</p>
      <p v-else-if="looking.length" class="text-sm text-quiet">{{ looking.join(', ') }} {{ looking.length > 1 ? 'have' : 'has' }} this open too.</p>
      <textarea ref="area" v-model="text" class="input min-h-36" :aria-label="mode === 'reply' ? 'Your answer' : 'Your note'" :placeholder="mode === 'reply' ? 'Write your answer' : 'Only people in your company can read this'" maxlength="20000" @keydown.ctrl.enter.prevent="text.trim() && send()" @keydown.meta.enter.prevent="text.trim() && send()" />
      <div v-if="mode === 'reply' && (handy.data.value?.replies.length || handy.data.value?.articles.length)" class="grid gap-2 sm:grid-cols-2">
        <select v-if="handy.data.value.replies.length" class="input" aria-label="Use a saved reply" @change="insert"><option value="">Use a saved reply…</option><option v-for="r in handy.data.value.replies" :key="r.id" :value="r.text">{{ r.name }}</option></select>
        <select v-if="handy.data.value.articles.length" class="input" aria-label="Add a link to a help article" @change="insert"><option value="">Link a help article…</option><option v-for="a in handy.data.value.articles" :key="a.id" :value="`${a.title}: ${a.address}`">{{ a.title }}</option></select>
      </div>
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.fields.value.text ?? form.problem.value }}</p>
      <div class="flex flex-wrap items-center gap-3">
        <select v-if="mode === 'reply'" v-model="then" class="input sm:w-auto" aria-label="After sending"><option value="WAITING">Then wait for the customer</option><option value="OPEN">Then keep it open</option><option value="SOLVED">Then mark it as solved</option></select>
        <UButton type="submit" :icon="mode === 'reply' ? 'i-lucide-send' : 'i-lucide-lock'" :disabled="form.busy.value || !text.trim()">{{ mode === 'reply' ? 'Send' : 'Save note' }}</UButton>
        <p class="min-w-0 text-sm break-all text-quiet">{{ mode === 'note' ? 'Never sent to the customer.' : email ? `Goes to ${email}` : 'There is no email address, so nothing is sent.' }}</p>
      </div>
    </div>
  </form>
</template>
