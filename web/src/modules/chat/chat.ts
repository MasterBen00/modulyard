import { useQueryClient, queryOptions } from '@tanstack/vue-query'
import { get } from '../../core/api'
import { formatDate, formatMoment, today } from '../../core/format'

export const api = '/api/chat'
export type Kind = 'PUBLIC' | 'ANNOUNCEMENT' | 'PRIVATE' | 'GROUP' | 'DIRECT'
export type Alerts = 'ALL' | 'MENTIONS' | 'NOTHING'
export interface Row { id: string; kind: Kind; name: string | null; topic: string | null; with: string[]; personId: string | null; unread: number; mentions: number; alerts: Alerts; mutedUntil: string | null; lastAt: string; archived: boolean; aboutRecord: boolean }
export interface Quiet { from: string | null; to: string | null; timeZone: string | null }
export interface Home { channels: Row[]; threads: number; quiet: Quiet; mayStart: boolean; mayAnnounce: boolean; guest: boolean }
export interface Found { id: string; kind: Kind; name: string; topic: string | null; people: number; archived: boolean }
export interface Person { id: string; name: string }
export interface Member extends Person { manager: boolean; here: boolean }
export interface About { id: string; kind: Kind; name: string | null; topic: string | null; people: Member[]; archived: boolean; member: boolean; mayManage: boolean; mayWrite: boolean; mayAnswer: boolean; readSeq: number; alerts: Alerts | null; mutedUntil: string | null; aboutRecord: boolean }
export interface Access { summary: string; rules: string[]; people: { id: string; name: string; manager: boolean; now: boolean; why: string }[]; more: number }
export interface Attached { id: string; name: string; look: 'IMAGE' | 'VOICE' | 'PDF' | 'FILE'; size: number; seconds: number | null }
export interface Message {
  id: string; channelId: string; seq: number; personId: string; person: string; text: string; at: string; edited: boolean; deleted: boolean; replyTo: string | null; replies: number; lastReplyAt: string | null
  pinned: boolean; saved: boolean; clientId: string | null; reactions: { emoji: string; count: number; mine: boolean; people: string[] }[]; files: Attached[]; mentions: Person[]; links: number
  poll: { kind: 'POLL' | 'LIST'; many: boolean; secret: boolean; closed: boolean; voters: number; options: { id: string; text: string; votes: number; mine: boolean; people: string[] }[] } | null
  /** Written by another program. */
  bot?: boolean
}
export interface Page { messages: Message[]; change: number; older: boolean; newer: boolean }
export interface Changes { messages: Message[]; change: number; reset: boolean }
export interface Thread { root: Message; replies: Message[]; following: boolean; readSeq: number }
export interface Place { message: Message; chat: string; kind: Kind }
export interface Hit { id: string; channelId: string; chat: string; kind: Kind; replyTo: string | null; person: string; at: string; snippet: string; file: string | null }
export interface Shared extends Attached { messageId: string; person: string; at: string }
export interface Card { open: boolean; type: string; typeTitle: string; id: string; name: string; archived: boolean; made: 'TASK' | 'TICKET' | 'NOTE' | null; lines: { title: string; value: string }[]; approval: string | null }
/** A record chosen to go with a message. */
export interface Chosen { type: string; id: string; name: string }
/** What somebody wrote and has not reached the server yet. */
export interface Draft { clientId: string; text: string; replyTo: string | null; files: Attached[]; mentions: Person[]; everyone: boolean; links: Chosen[]; at: string; failed: string }

export const homeQuery = queryOptions({ queryKey: ['chat', 'home'], queryFn: () => get<Home>(`${api}/home`) })
export const useRefresh = () => {
  const client = useQueryClient()
  return () => client.invalidateQueries({ queryKey: ['chat'] })
}

export const icons: Record<Kind, string> = { PUBLIC: 'i-lucide-hash', ANNOUNCEMENT: 'i-lucide-megaphone', PRIVATE: 'i-lucide-lock', GROUP: 'i-lucide-users', DIRECT: 'i-lucide-user-round' }
export const isOpen = (kind: Kind) => kind === 'PUBLIC' || kind === 'ANNOUNCEMENT'
export const titleOf = (row: Pick<Row, 'name' | 'with'>) => row.name ?? (row.with.join(', ') || 'You')
export const quietRow = (row: Row) => !!row.mutedUntil || row.alerts === 'NOTHING'
/** What asks for an answer: everything between few people, and elsewhere only what names this person. */
export const countOf = (home: Home) => home.threads + home.channels.filter((c) => !quietRow(c)).reduce((sum, c) => sum + (isOpen(c.kind) || c.kind === 'PRIVATE' ? c.mentions : c.unread), 0)
export const emojis = ['👍', '✅', '❤️', '😂', '🎉', '👀', '🙏', '😮']

export const time = (at: string) => formatMoment(at).split(', ').at(-1)!
export const day = (at: string) => formatMoment(at).split(', ').slice(0, -1).join(', ')
export const dayTitle = (at: string) => (day(at) === formatDate(today()) ? 'Today' : day(at))
export const shortWhen = (at: string) => (day(at) === formatDate(today()) ? time(at) : day(at))
export const length = (seconds: number) => `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`
export const size = (bytes: number) => (bytes < 1_000_000 ? `${Math.max(1, Math.round(bytes / 1000))} KB` : `${(bytes / 1_000_000).toFixed(1)} MB`)

export const linkTo = (message: { id: string; channelId: string; replyTo: string | null }) => ({ path: `/chat/${message.channelId}`, query: { m: message.id } })

/** Puts new and changed messages in their place. Those outside the part that is shown are left out, as they are loaded when somebody gets there. */
export function merge(shown: Message[], next: Message[], { newer = false } = {}): Message[] {
  const list = [...shown]
  for (const m of next) {
    const at = list.findIndex((x) => x.id === m.id)
    if (at >= 0) list[at] = m
    else if (!list.length ? !newer : m.seq > list.at(-1)!.seq ? !newer : m.seq > list[0]!.seq) list.push(m)
  }
  return list.sort((a, b) => a.seq - b.seq)
}
