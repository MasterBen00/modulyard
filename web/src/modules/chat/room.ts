import { useQueryClient } from '@tanstack/vue-query'
import { computed, onBeforeUnmount, reactive, ref, shallowRef } from 'vue'
import { get, post, Problem, unreachable } from '../../core/api'
import { api, merge, type Changes, type Draft, type Message, type Page, type Thread } from './chat'
import { hear } from './live'

/** Kept while the app is open, so an unsent message survives going to another screen. Never written to the device. */
const unsent = reactive(new Map<string, Draft[]>())
export interface Writing { text: string; files: Draft['files']; links: Draft['links']; mentions: Draft['mentions'] }
const writing = new Map<string, Writing>()
/** What is being typed in a place, a chat or a thread. */
export function draftOf(place: string): Writing {
  if (!writing.has(place)) writing.set(place, reactive({ text: '', files: [], links: [], mentions: [] }))
  return writing.get(place)!
}
export function forgetDrafts() {
  unsent.clear()
  writing.clear()
}

/** The messages of one open chat, kept up to date. */
export function useRoom(channel: string) {
  const client = useQueryClient()
  const messages = shallowRef<Message[]>([])
  const older = ref(false)
  const newer = ref(false)
  const ready = ref(false)
  const problem = ref('')
  const thread = shallowRef<Thread | null>(null)
  /** Who is writing, with the thread they write in, until when. */
  const typing = ref<{ person: string; thread: string | null; until: number }[]>([])
  let change = 0
  let busy = false
  let again = false
  let later = 0
  let misses = 0
  let gone = false
  const waitingHere = computed(() => unsent.get(channel) ?? [])

  function take(next: Message[]) {
    if (!next.length) return
    const mine = new Set(next.map((m) => m.clientId).filter(Boolean))
    if (waitingHere.value.some((d) => mine.has(d.clientId))) unsent.set(channel, waitingHere.value.filter((d) => !mine.has(d.clientId)))
    messages.value = merge(messages.value, next.filter((m) => !m.replyTo), { newer: newer.value })
    const open = thread.value
    if (open) thread.value = { ...open, root: next.find((m) => m.id === open.root.id) ?? open.root, replies: merge(open.replies, next.filter((m) => m.replyTo === open.root.id)) }
    const here = next.map((m) => m.personId)
    typing.value = typing.value.filter((t) => !here.includes(t.person))
  }

  async function load(around?: number) {
    try {
      const page = await get<Page>(`${api}/channels/${channel}/messages${around ? `?around=${around}` : ''}`)
      if (gone) return
      const opening = !ready.value
      messages.value = page.messages
      older.value = page.older
      newer.value = page.newer
      change = page.change
      problem.value = ''
      ready.value = true
      if (opening) void catchUp()
    } catch (error) {
      problem.value = error instanceof Error ? error.message : 'Something went wrong.'
    }
  }
  async function more(where: 'older' | 'newer') {
    const edge = where === 'older' ? messages.value[0] : messages.value.at(-1)
    if (!edge) return
    const page = await get<Page>(`${api}/channels/${channel}/messages?${where === 'older' ? 'before' : 'after'}=${edge.seq}`)
    if (gone) return
    if (where === 'older') { messages.value = [...page.messages, ...messages.value]; older.value = page.older }
    else { messages.value = [...messages.value, ...page.messages]; newer.value = page.newer }
  }

  /** Asks for everything after the last known change, one question at a time, so nothing is missed or shown in the wrong order. */
  async function catchUp() {
    clearTimeout(later)
    if (gone || !ready.value) return
    if (busy) { again = true; return }
    busy = true
    try {
      do {
        again = false
        const next = await get<Changes>(`${api}/channels/${channel}/changes?after=${change}`)
        if (gone) return
        if (next.reset) {
          await load()
          if (thread.value) await openThread(thread.value.root.id)
        } else {
          change = next.change
          take(next.messages)
        }
        misses = 0
      } while (again)
    } catch (error) {
      // The signal is gone, and there may not be another one for hours.
      if (unreachable(error) && !gone) later = window.setTimeout(() => void catchUp(), Math.min(30_000, 2 ** misses++ * 1000))
      // Out of the chat.
      if (error instanceof Problem && [403, 404].includes(error.status)) {
        messages.value = []
        thread.value = null
        ready.value = false
        problem.value = 'You cannot open this chat any more.'
        await client.invalidateQueries({ queryKey: ['chat'] })
      }
    } finally {
      busy = false
    }
  }

  async function openThread(message: string) {
    thread.value = await get<Thread>(`${api}/messages/${message}/thread`)
    return thread.value
  }

  function put(draft: Draft) {
    const list = waitingHere.value
    unsent.set(channel, list.some((d) => d.clientId === draft.clientId) ? list.map((d) => (d.clientId === draft.clientId ? draft : d)) : [...list, draft])
  }
  /** Sends with the number the message got when it was written, so trying again never makes a second one. */
  async function send(draft: Draft) {
    put({ ...draft, failed: '' })
    for (let tries = 0; ; tries++) {
      try {
        const sent = await post<Message>(`${api}/channels/${channel}/messages`, {
          clientId: draft.clientId, text: draft.text, replyTo: draft.replyTo, files: draft.files.map((f) => f.id), mentions: draft.mentions.map((p) => p.id), everyone: draft.everyone, links: draft.links.map((l) => ({ type: l.type, id: l.id })),
        })
        if (newer.value && !draft.replyTo) await load()
        take([sent])
        return
      } catch (error) {
        if (unreachable(error) && tries < 2) { await new Promise((r) => setTimeout(r, 1000 * (tries + 1))); continue }
        put({ ...draft, failed: error instanceof Error ? error.message : 'It was not sent.' })
        return
      }
    }
  }
  const drop = (clientId: string) => unsent.set(channel, waitingHere.value.filter((d) => d.clientId !== clientId))

  const quiet = hear((signal) => {
    if (signal.kind === 'READY' || (signal.kind === 'MESSAGES' && signal.channel === channel)) void catchUp()
    if (signal.kind === 'LIST' || (signal.kind === 'CHANNEL' && signal.channel === channel)) { void catchUp(); void client.invalidateQueries({ queryKey: ['chat', 'about', channel] }) }
    if (signal.kind === 'TYPING' && signal.channel === channel) typing.value = [...typing.value.filter((t) => t.person !== signal.person), { person: signal.person!, thread: signal.thread ?? null, until: Date.now() + 6000 }]
  })
  const timer = setInterval(() => { if (typing.value.length) typing.value = typing.value.filter((t) => t.until > Date.now()) }, 1000)
  onBeforeUnmount(() => { gone = true; quiet(); clearInterval(timer); clearTimeout(later) })

  return { messages, older, newer, ready, problem, thread, typing, waiting: waitingHere, load, more, openThread, send, drop, take }
}
export type Room = ReturnType<typeof useRoom>

/** Browsers give randomUUID only to safe addresses, and some install this inside an office without https. */
export function randomId(): string {
  if (crypto.randomUUID) return crypto.randomUUID()
  const b = crypto.getRandomValues(new Uint8Array(16))
  b[6] = (b[6]! & 0x0f) | 0x40
  b[8] = (b[8]! & 0x3f) | 0x80
  return [...b].map((x, i) => ([4, 6, 8, 10].includes(i) ? '-' : '') + x.toString(16).padStart(2, '0')).join('')
}
