<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, nextTick, onBeforeUnmount, onMounted, ref, useId, useTemplateRef } from 'vue'
import { get, post, put, remove } from '../../core/api'
import { iconOf } from '../../core/menu'
import { attempt, toast } from '../../core/ui/toast'
import { commandIn, fitting } from './commands'
import { api, length, type Attached, type Draft, type Message, type Person } from './chat'
import { draftOf, randomId } from './room'
import LaterDialog from './LaterDialog.vue'
import MarkedText from './MarkedText'
import PollDialog from './PollDialog.vue'
import ShareDialog from './ShareDialog.vue'

/** @prop thread the message that is answered here; @prop editing the message that is changed here */
const props = defineProps<{ channel: string; thread?: string; editing?: Message; placeholder: string; everyone?: boolean }>()
const emit = defineEmits<{ send: [draft: Draft]; done: [changed?: Message]; editLast: [] }>()

const place = props.thread ?? props.channel
const draft = draftOf(props.editing ? `edit ${props.editing.id}` : place)
if (props.editing) Object.assign(draft, { text: props.editing.text, mentions: [...props.editing.mentions] })
const id = useId()
const box = useTemplateRef<HTMLTextAreaElement>('box')
const picker = useTemplateRef<HTMLInputElement>('picker')
const uploading = ref(0)
const sharing = ref(false)
const asking = ref(false)
const later = ref(false)
const saving = ref(false)
const empty = computed(() => !draft.text.trim() && !draft.files.length && !draft.links.length)

// Mentions

const options = ref<Person[]>([])
const active = ref(0)
const EVERYONE: Person = { id: 'everyone', name: 'everyone' }
let asked = 0
/** The part after an @ that is being typed, up to the cursor. */
const wanted = () => /(?:^|[\s(])@([^\s@][^\n@]{0,30}|)$/.exec(draft.text.slice(0, box.value?.selectionStart ?? 0))?.[1]
async function suggest() {
  const typed = wanted()
  const turn = ++asked
  if (typed === undefined) return void (options.value = [])
  const found = await get<Person[]>(`${api}/people?channel=${props.channel}&search=${encodeURIComponent(typed)}`).catch(() => [])
  if (turn !== asked) return
  options.value = [...(props.everyone && 'everyone'.startsWith(typed.toLowerCase()) ? [EVERYONE] : []), ...found].slice(0, 8)
  active.value = 0
}
async function mention(person: Person) {
  const at = box.value!.selectionStart
  const before = draft.text.slice(0, at).replace(/@[^@]*$/, `@${person.name} `)
  draft.text = before + draft.text.slice(at)
  if (person !== EVERYONE && !draft.mentions.some((p) => p.id === person.id)) draft.mentions.push(person)
  options.value = []
  await nextTick()
  box.value?.setSelectionRange(before.length, before.length)
  box.value?.focus()
}

// Questions with a slash

interface Offer { word: string; hint: string; about: string }
interface Answer { text: string; records: { type: string; id: string; name: string }[] }
const slash = computed(() => !props.editing && draft.text.startsWith('/'))
const offers = useQuery({ queryKey: ['chat', 'commands'], queryFn: () => get<Offer[]>(`${api}/commands`), enabled: slash, staleTime: 300_000 })
const fits = computed(() => (slash.value ? fitting(offers.data.value ?? [], draft.text) : []))
const answer = ref<(Answer & { question: string }) | null>(null)
async function pick(offer: Offer) {
  draft.text = `/${offer.word}${offer.hint ? ' ' : ''}`
  await nextTick()
  box.value?.focus()
  if (!offer.hint) await send()
}
/** Tells whether the text was a question for the app, and not a message. */
async function ask() {
  const wish = slash.value ? commandIn(draft.text) : null
  if (!wish || !(offers.data.value ?? (await offers.refetch()).data)?.some((o) => o.word === wish.word)) return false
  saving.value = true
  const question = draft.text.trim()
  if (await attempt(async () => { answer.value = { ...(await post<Answer>(`${api}/commands`, wish)), question } })) draft.text = ''
  saving.value = false
  return true
}
function share() {
  draft.text = answer.value!.text
  draft.links = answer.value!.records.slice(0, 5).map((r) => ({ type: r.type, id: r.id, name: r.name }))
  answer.value = null
  box.value?.focus()
}

// Typing

let told = 0
function typed() {
  void suggest()
  if (props.editing || !draft.text.trim() || Date.now() - told < 3000) return
  told = Date.now()
  post(`${api}/channels/${props.channel}/typing`, { thread: props.thread }).catch(() => { /* Only a courtesy. */ })
}
function key(event: KeyboardEvent) {
  // While a word is being put together, as in Japanese, Enter belongs to the keyboard.
  if (event.isComposing) return
  if (options.value.length) {
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') { event.preventDefault(); active.value = (active.value + (event.key === 'ArrowDown' ? 1 : -1) + options.value.length) % options.value.length; return }
    if (event.key === 'Enter' || event.key === 'Tab') { event.preventDefault(); void mention(options.value[active.value]!); return }
    if (event.key === 'Escape') { event.preventDefault(); event.stopPropagation(); options.value = []; return }
  }
  if (fits.value.length && event.key === 'Tab') { event.preventDefault(); void pick(fits.value[0]!); return }
  if (event.key === 'Enter' && !event.shiftKey) { event.preventDefault(); void send() }
  else if (event.key === 'Escape' && props.editing) { event.stopPropagation(); emit('done') }
  else if (event.key === 'ArrowUp' && !props.editing && empty.value) { event.preventDefault(); emit('editLast') }
  else if ((event.ctrlKey || event.metaKey) && 'bi'.includes(event.key.toLowerCase())) { event.preventDefault(); wrap(event.key.toLowerCase() === 'b' ? '*' : '_') }
}
async function wrap(mark: string) {
  const el = box.value!
  const [from, to] = [el.selectionStart, el.selectionEnd]
  draft.text = `${draft.text.slice(0, from)}${mark}${draft.text.slice(from, to)}${mark}${draft.text.slice(to)}`
  await nextTick()
  el.focus()
  el.setSelectionRange(from + mark.length, to + mark.length)
}
async function list() {
  const el = box.value!
  const from = draft.text.lastIndexOf('\n', el.selectionStart - 1) + 1
  const to = Math.max(el.selectionEnd, from)
  const lines = draft.text.slice(from, to).split('\n').map((l) => `- ${l}`).join('\n')
  draft.text = draft.text.slice(0, from) + lines + draft.text.slice(to)
  await nextTick()
  el.focus()
  el.setSelectionRange(from + lines.length, from + lines.length)
}

// Files

async function add(files: Iterable<File>, seconds?: number) {
  for (const file of files) {
    if (draft.files.length + uploading.value >= 10) return toast('Send at most 10 files at once.', true)
    if (file.size > 25_000_000) { toast(`${file.name} is larger than 25 MB.`, true); continue }
    uploading.value++
    await attempt(async () => {
      const body = new FormData()
      body.append('file', file)
      const made = await post<{ id: string }>(`${api}/channels/${props.channel}/files${seconds ? `?seconds=${seconds}` : ''}`, body)
      const look = seconds ? 'VOICE' : file.type.startsWith('image/') ? 'IMAGE' : file.type === 'application/pdf' ? 'PDF' : 'FILE'
      draft.files.push({ id: made.id, name: file.name, look, size: file.size, seconds: seconds ?? null })
    })
    uploading.value--
  }
}
function chosen(event: Event) {
  const input = event.target as HTMLInputElement
  void add([...(input.files ?? [])])
  input.value = ''
}
function paste(event: ClipboardEvent) {
  const files = [...(event.clipboardData?.files ?? [])]
  if (props.editing || !files.length) return
  event.preventDefault()
  void add(files)
}
async function take(file: Attached) {
  draft.files.splice(draft.files.findIndex((f) => f.id === file.id), 1)
  await remove(`${api}/files/${file.id}`).catch(() => { /* It goes by itself after a day. */ })
}
defineExpose({ add, focus: () => box.value?.focus() })

// Voice

const LONGEST = 300
const seconds = ref(-1)
let recorder: MediaRecorder | null = null
let clock = 0
let keep = false
async function record() {
  let sound: MediaStream
  try {
    sound = await navigator.mediaDevices.getUserMedia({ audio: true })
  } catch {
    return toast('The microphone cannot be used. Allow it for this site in your browser first.', true)
  }
  const type = ['audio/webm;codecs=opus', 'audio/mp4', 'audio/ogg;codecs=opus'].find((t) => MediaRecorder.isTypeSupported(t))
  const parts: Blob[] = []
  recorder = new MediaRecorder(sound, type ? { mimeType: type } : undefined)
  recorder.ondataavailable = (e) => parts.push(e.data)
  recorder.onstop = () => {
    clearInterval(clock)
    sound.getTracks().forEach((t) => t.stop())
    const lasted = Math.max(1, seconds.value)
    seconds.value = -1
    const mime = recorder?.mimeType ?? 'audio/webm'
    recorder = null
    if (keep) void add([new File(parts, `Voice note.${mime.includes('mp4') ? 'm4a' : mime.includes('ogg') ? 'ogg' : 'webm'}`, { type: mime })], lasted)
  }
  keep = false
  recorder.start()
  seconds.value = 0
  clock = window.setInterval(() => { if (++seconds.value >= LONGEST) stop(true) }, 1000)
}
function stop(use: boolean) { keep = use; recorder?.stop() }
onBeforeUnmount(() => { if (recorder) stop(false) })
const mayRecord = typeof MediaRecorder !== 'undefined' && !!navigator.mediaDevices

// Sending

async function send() {
  if (empty.value || uploading.value || saving.value) return
  if (await ask()) return
  if (draft.text.length > 10_000) return toast('Use at most 10,000 characters.', true)
  // Only those whose name is still in the text.
  const mentions = draft.mentions.filter((p) => draft.text.includes(`@${p.name}`))
  const everyone = !!props.everyone && /(?:^|[\s(])@everyone(?!\w)/.test(draft.text)
  if (props.editing) {
    saving.value = true
    const worked = await attempt(async () => emit('done', await put<Message>(`${api}/messages/${props.editing!.id}`, { text: draft.text, mentions: mentions.map((p) => p.id), everyone })))
    saving.value = false
    if (!worked) box.value?.focus()
    return
  }
  emit('send', { clientId: randomId(), text: draft.text.trim(), replyTo: props.thread ?? null, files: [...draft.files], mentions, everyone, links: [...draft.links], at: new Date().toISOString(), failed: '' })
  Object.assign(draft, { text: '', files: [], links: [], mentions: [] })
  options.value = []
  told = 0
  box.value?.focus()
}
onMounted(async () => {
  // A phone would open its keyboard over the messages.
  if (props.editing || matchMedia('(hover: hover)').matches) { await nextTick(); box.value?.focus() }
})
const tools = [['i-lucide-bold', 'Bold', () => wrap('*')], ['i-lucide-italic', 'Italic', () => wrap('_')], ['i-lucide-code', 'Code', () => wrap('`')], ['i-lucide-list', 'List', list]] as [string, string, () => void][]
</script>

<template>
  <form class="relative rounded-xl border border-edge bg-panel shadow-xs focus-within:border-brand" @submit.prevent="send">
    <ul v-if="options.length" :id="`${id}-people`" role="listbox" aria-label="People" class="panel absolute bottom-full left-0 z-20 mb-1 w-64 max-w-full overflow-hidden py-1 text-sm shadow-lg">
      <li v-for="(p, i) in options" :id="`${id}-person-${i}`" :key="p.id" role="option" :aria-selected="i === active" class="flex cursor-pointer items-center gap-2 px-3 py-1.5" :class="i === active && 'bg-raised'" @mousedown.prevent="mention(p)" @mousemove="active = i">
        <UIcon v-if="p.id === 'everyone'" name="i-lucide-users" class="size-5 text-quiet" /><UAvatar v-else :alt="p.name" size="2xs" /><span class="truncate">{{ p.name }}</span><span v-if="p.id === 'everyone'" class="ml-auto text-xs text-quiet">All people here</span>
      </li>
    </ul>
    <ul v-if="fits.length" aria-label="Commands" class="panel absolute bottom-full left-0 z-20 mb-1 w-80 max-w-full overflow-hidden py-1 text-sm shadow-lg">
      <li v-for="o in fits" :key="o.word"><button type="button" class="block w-full px-3 py-1.5 text-left hover:bg-raised" @click="pick(o)"><span class="font-medium">/{{ o.word }}</span><span v-if="o.hint" class="ml-1.5 text-quiet">{{ o.hint }}</span><span class="block text-xs text-quiet">{{ o.about }}</span></button></li>
    </ul>
    <section v-if="answer" class="mx-3 mt-3 rounded-lg border border-line bg-raised/50 p-3 text-sm" aria-label="Answer" aria-live="polite">
      <p class="flex items-center gap-1.5 text-xs text-quiet"><UIcon name="i-lucide-eye" class="size-3.5 shrink-0" /><span class="min-w-0 flex-1 truncate">Only you see this. {{ answer.question }}</span><UButton size="xs" color="neutral" variant="ghost" icon="i-lucide-x" aria-label="Close the answer" @click="answer = null" /></p>
      <div class="max-h-60 overflow-y-auto break-words"><MarkedText :text="answer.text" /></div>
      <UButton class="mt-2" size="xs" color="neutral" variant="outline" icon="i-lucide-share" @click="share">Put it in a message</UButton>
    </section>
    <ul v-if="draft.files.length || draft.links.length || uploading" class="flex flex-wrap gap-1.5 px-3 pt-2.5 text-sm" aria-label="Goes with the message">
      <li v-for="f in draft.files" :key="f.id" class="flex max-w-full items-center gap-1.5 rounded-lg border border-line bg-raised/60 py-1 pr-1 pl-2.5"><UIcon :name="f.look === 'VOICE' ? 'i-lucide-mic' : f.look === 'IMAGE' ? 'i-lucide-image' : 'i-lucide-file'" class="size-4 shrink-0 text-quiet" /><span class="truncate">{{ f.look === 'VOICE' ? `Voice note, ${length(f.seconds!)}` : f.name }}</span><button type="button" class="grid size-6 shrink-0 place-items-center rounded hover:bg-panel" :aria-label="`Take ${f.name} away`" @click="take(f)"><UIcon name="i-lucide-x" class="size-3.5" /></button></li>
      <li v-for="(l, i) in draft.links" :key="l.id" class="flex max-w-full items-center gap-1.5 rounded-lg border border-line bg-raised/60 py-1 pr-1 pl-2.5"><UIcon :name="iconOf(l.type)" class="size-4 shrink-0 text-quiet" /><span class="truncate">{{ l.name }}</span><button type="button" class="grid size-6 shrink-0 place-items-center rounded hover:bg-panel" :aria-label="`Take ${l.name} away`" @click="draft.links.splice(i, 1)"><UIcon name="i-lucide-x" class="size-3.5" /></button></li>
      <li v-if="uploading" class="flex items-center gap-1.5 px-1 py-1 text-quiet"><UIcon name="i-lucide-loader-circle" class="size-4 animate-spin" />Uploading…</li>
    </ul>
    <textarea
      ref="box" v-model="draft.text" rows="1" class="field-sizing-content block max-h-48 min-h-10 w-full resize-none bg-transparent px-3.5 pt-2.5 pb-1 text-sm outline-none placeholder:text-dimmed" :placeholder :aria-label="editing ? 'Change message' : placeholder"
      role="combobox" aria-autocomplete="list" :aria-expanded="!!options.length" :aria-controls="`${id}-people`" :aria-activedescendant="options.length ? `${id}-person-${active}` : undefined" enterkeyhint="send"
      @input="typed" @click="suggest" @keydown="key" @blur="options = []" @paste="paste"
    />
    <div v-if="seconds >= 0" class="flex items-center gap-2 px-2 pb-2 text-sm">
      <span class="ml-1.5 size-2.5 animate-pulse rounded-full bg-bad" /><span role="timer" class="mr-auto tabular-nums">Recording {{ length(seconds) }}</span>
      <UButton size="sm" color="neutral" variant="ghost" @click="stop(false)">Throw away</UButton><UButton size="sm" icon="i-lucide-check" @click="stop(true)">Use</UButton>
    </div>
    <div v-else class="flex items-center gap-0.5 px-1.5 pb-1.5">
      <template v-if="!editing">
        <UButton size="sm" color="neutral" variant="ghost" icon="i-lucide-paperclip" aria-label="Add files" title="Add files" @click="picker?.click()" />
        <input ref="picker" type="file" multiple class="hidden" aria-label="Files" @change="chosen" />
        <UButton v-if="mayRecord" size="sm" color="neutral" variant="ghost" icon="i-lucide-mic" aria-label="Record a voice note" title="Record a voice note" @click="record" />
        <UButton size="sm" color="neutral" variant="ghost" icon="i-lucide-link" aria-label="Share a record" title="Share a record" @click="sharing = true" />
        <template v-if="!thread">
          <UButton size="sm" color="neutral" variant="ghost" icon="i-lucide-chart-bar-big" aria-label="Vote or list" title="Vote or list" @click="asking = true" />
          <UButton size="sm" color="neutral" variant="ghost" icon="i-lucide-clock" aria-label="Send later" title="Send later" @click="later = true" />
        </template>
        <span class="mx-1 hidden h-5 w-px bg-line sm:block" />
      </template>
      <UButton v-for="[icon, title, run] in tools" :key="title" class="hidden sm:inline-flex" size="sm" color="neutral" variant="ghost" :icon :aria-label="title" :title @click="run" />
      <span class="ml-auto" />
      <template v-if="editing"><UButton size="sm" color="neutral" variant="ghost" @click="emit('done')">Cancel</UButton><UButton size="sm" type="submit" :loading="saving" :disabled="empty && !editing.files.length && !editing.links">Save</UButton></template>
      <UButton v-else size="sm" type="submit" icon="i-lucide-send-horizontal" aria-label="Send" title="Send" :disabled="empty || !!uploading" />
    </div>
    <PollDialog v-if="asking" :channel @close="asking = false" />
    <LaterDialog v-if="later" :channel :text="draft.text" @close="later = false" @planned="draft.text = ''" />
    <ShareDialog v-if="sharing" @close="sharing = false" @chosen="(r) => { sharing = false; if (draft.links.length < 5) draft.links.push(r) }" />
  </form>
</template>
