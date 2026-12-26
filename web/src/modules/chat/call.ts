import { computed, reactive, ref, shallowRef } from 'vue'
import { get, post } from '../../core/api'
import { me } from '../../core/session'
import { toast } from '../../core/ui/toast'
import { api } from './chat'
import { hear } from './live'

export interface Someone { place: string; personId: string; person: string }
export interface Call { id: string; channelId: string; startedBy: string; starter: string; startedAt: string; rings: boolean; people: Someone[] }
interface Note { from: string; body: { description?: RTCSessionDescriptionInit; candidate?: RTCIceCandidateInit } }
/** One other window in the call. */
interface Other { peer: RTCPeerConnection; stream: MediaStream; making: boolean; ignoring: boolean; sending: RTCRtpSender | null; queue: Promise<void> }

/** The call this window is in. One at a time, and it goes on while the person looks at other pages. */
export const call = shallowRef<Call | null>(null)
export const joining = ref(false)
export const muted = ref(false)
/** What this window shows of itself. */
export const showing = ref<'camera' | 'screen' | null>(null)
export const own = shallowRef<MediaStream | null>(null)
/** Picture and sound of the others, by window. The number changes when a picture comes or goes. */
export const streams = reactive(new Map<string, { stream: MediaStream; picture: boolean; state: RTCPeerConnectionState }>())
export const place = ref('')
export const others = computed(() => call.value?.people.filter((p) => p.place !== place.value) ?? [])

const peers = new Map<string, Other>()
let sound: MediaStream | null = null
let servers: RTCIceServer[] = []
let timer = 0
let quiet = () => {}

const send = (to: string, body: Note['body']) => post(`${api}/calls/${call.value!.id}/notes`, { place: place.value, to, body }).catch(() => { /* The next beat finds out whether the call is still there. */ })

/** Both sides may want to change something at the same moment. Then the one with the smaller number gives way, as the WebRTC standard describes it. */
function connect(to: string): Other {
  const known = peers.get(to)
  if (known) return known
  const peer = new RTCPeerConnection({ iceServers: servers })
  const other: Other = { peer, stream: new MediaStream(), making: false, ignoring: false, sending: null, queue: Promise.resolve() }
  peers.set(to, other)
  const tell = () => streams.set(to, { stream: other.stream, picture: other.stream.getVideoTracks().some((t) => !t.muted), state: peer.connectionState })
  tell()
  if (sound) sound.getTracks().forEach((t) => peer.addTrack(t, sound!))
  // Without a microphone this side still wants to hear.
  else peer.addTransceiver('audio', { direction: 'recvonly' })
  if (own.value) other.sending = peer.addTrack(own.value.getVideoTracks()[0]!, own.value)
  peer.onicecandidate = ({ candidate }) => { if (candidate) void send(to, { candidate: candidate.toJSON() }) }
  peer.onconnectionstatechange = () => { tell(); if (peer.connectionState === 'failed') peer.restartIce() }
  peer.onnegotiationneeded = async () => {
    try {
      other.making = true
      await peer.setLocalDescription()
      await send(to, { description: peer.localDescription!.toJSON() })
    } catch { /* The connection was closed meanwhile. */ } finally { other.making = false }
  }
  peer.ontrack = ({ track }) => {
    if (track.kind === 'video') other.stream.getVideoTracks().forEach((t) => other.stream.removeTrack(t))
    other.stream.addTrack(track)
    track.onmute = track.onunmute = track.onended = tell
    tell()
  }
  return other
}

async function read(from: string, body: Note['body']) {
  const other = connect(from)
  const { peer } = other
  if (body.description) {
    const clash = body.description.type === 'offer' && (other.making || peer.signalingState !== 'stable')
    other.ignoring = clash && place.value > from
    if (other.ignoring) return
    await peer.setRemoteDescription(body.description)
    if (body.description.type === 'offer') {
      await peer.setLocalDescription()
      await send(from, { description: peer.localDescription!.toJSON() })
    }
  } else if (body.candidate) {
    try { await peer.addIceCandidate(body.candidate) } catch (e) { if (!other.ignoring) throw e }
  }
}

function drop(to: string) {
  peers.get(to)?.peer.close()
  peers.delete(to)
  streams.delete(to)
}

let beating: Promise<void> | null = null
let again = false
/** Says that this window is still there, and picks up what the others sent. Never two at once, or the notes would come in the wrong order. */
async function beat() {
  if (beating) { again = true; return }
  beating = (async () => {
    do {
      again = false
      const now = call.value
      if (!now) return
      try {
        const { call: next, notes } = await post<{ call: Call | null; notes: Note[] }>(`${api}/calls/${now.id}/beat`, { place: place.value })
        if (call.value?.id !== now.id) return
        if (!next?.people.some((p) => p.place === place.value)) throw Object.assign(new Error('gone'), { status: 404 })
        call.value = next
        const here = new Set(others.value.map((p) => p.place))
        for (const known of peers.keys()) if (!here.has(known)) drop(known)
        for (const note of notes) if (here.has(note.from)) {
          const other = connect(note.from)
          other.queue = other.queue.then(() => read(note.from, note.body)).catch((e) => console.warn('A note of a call could not be used', e))
        }
      } catch (e) {
        // Without a connection to the server the call itself goes on. It ends only when the server says so.
        if ([401, 403, 404].includes((e as { status?: number }).status ?? 0)) { end(); toast('The call has ended') }
        return
      }
    } while (again)
  })().finally(() => (beating = null))
  await beating
}

export async function join(channel: string) {
  if (joining.value || call.value) return
  joining.value = true
  try {
    try {
      sound = await navigator.mediaDevices.getUserMedia({ audio: { echoCancellation: true, noiseSuppression: true } })
    } catch {
      sound = null
      toast('No microphone, so the others cannot hear you', true)
    }
    place.value = crypto.randomUUID()
    const joined = await post<{ call: Call; servers: { urls: string[]; username: string | null; credential: string | null }[] }>(`${api}/channels/${channel}/call`, { place: place.value })
    servers = joined.servers.map((s) => ({ urls: s.urls, ...(s.username ? { username: s.username, credential: s.credential! } : {}) }))
    muted.value = !sound
    call.value = joined.call
    // Whoever comes later calls those who are there, so nobody waits for the other.
    others.value.forEach((p) => connect(p.place))
    quiet = hear((signal) => { if (['NOTE', 'CALL', 'READY'].includes(signal.kind)) void beat() })
    timer = window.setInterval(() => void beat(), 10_000)
    window.addEventListener('pagehide', leaveNow)
  } catch (e) {
    sound?.getTracks().forEach((t) => t.stop())
    sound = null
    toast(e instanceof Error ? e.message : 'The call did not start', true)
  } finally { joining.value = false }
}

function end() {
  quiet()
  clearInterval(timer)
  window.removeEventListener('pagehide', leaveNow)
  for (const to of [...peers.keys()]) drop(to)
  ;[sound, own.value].forEach((s) => s?.getTracks().forEach((t) => t.stop()))
  sound = own.value = null
  showing.value = null
  call.value = null
}
export async function leave() {
  const now = call.value
  if (!now) return
  end()
  await post(`${api}/calls/${now.id}/leave`, { place: place.value }).catch(() => { /* The others see it after some seconds. */ })
}
function leaveNow() {
  const token = decodeURIComponent(/XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '')
  if (call.value) void fetch(`${api}/calls/${call.value.id}/leave`, { method: 'POST', keepalive: true, headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': token }, body: JSON.stringify({ place: place.value }) })
}

export function mute() {
  muted.value = !muted.value
  sound?.getAudioTracks().forEach((t) => (t.enabled = !muted.value))
}

function hide() {
  own.value?.getTracks().forEach((t) => t.stop())
  for (const o of peers.values()) if (o.sending) { o.peer.removeTrack(o.sending); o.sending = null }
  own.value = null
  showing.value = null
}
/** The camera or the screen, one of them. Pressing again stops it. */
export async function show(what: 'camera' | 'screen') {
  const before = showing.value
  let next: MediaStream | null = null
  if (before !== what) {
    try {
      next = what === 'camera' ? await navigator.mediaDevices.getUserMedia({ video: { width: { ideal: 1280 }, height: { ideal: 720 } } }) : await navigator.mediaDevices.getDisplayMedia({ video: true })
    } catch {
      if (what === 'camera') toast('The camera cannot be used', true)
      return
    }
  }
  hide()
  if (!next || !call.value) { next?.getTracks().forEach((t) => t.stop()); return }
  own.value = next
  showing.value = what
  const track = next.getVideoTracks()[0]!
  // The browser has its own button for ending a shared screen.
  track.onended = () => { if (own.value === next) hide() }
  for (const o of peers.values()) o.sending = o.peer.addTrack(track, next)
}

/** The call in another chat, for the buttons there. */
export const callOf = (channel: string) => ({ queryKey: ['chat', 'call', channel], queryFn: () => get<Call | null>(`${api}/channels/${channel}/call`).then((c) => c || null) })
export const mineToo = (c: Call | null | undefined) => !!c?.people.some((p) => p.personId === me.value?.userId)
