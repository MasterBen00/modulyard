import { Problem } from '../../core/api'
import type { Cue } from './types'

// Seconds end at 59. Minutes may go on without hours, as some programs write them.
const TIME = /^\s*(?:(\d+):)?(\d{1,2}):([0-5]\d)[.,](\d{1,3})\s*-->\s*(?:(\d+):)?(\d{1,2}):([0-5]\d)[.,](\d{1,3})/
const seconds = (h: string | undefined, m: string, s: string, part: string) => Number(h ?? 0) * 3600 + Number(m) * 60 + Number(s) + Number(part.padEnd(3, '0')) / 1000
const signs: Record<string, string> = { '&lt;': '<', '&gt;': '>', '&nbsp;': ' ', '&lrm;': '', '&rlm;': '', '&amp;': '&' }

/** Reads WebVTT and SubRip files, which look nearly the same. Styles, notes and places on the picture are left out. */
export function readCaptions(file: string): Cue[] {
  const found: Cue[] = []
  for (const part of file.replace(/^\uFEFF/, '').replace(/\r\n?/g, '\n').split(/\n[ \t]*\n/)) {
    const lines = part.split('\n')
    const at = lines.findIndex((l) => TIME.test(l))
    if (at < 0 || at > 2 || /^(NOTE|STYLE|REGION)\b/.test(lines[0]!)) continue
    const t = TIME.exec(lines[at]!)!
    const text = lines.slice(at + 1).join('\n').replace(/<[^>]*>|\{\\[^}]*\}/g, '').replace(/&[a-z]+;/g, (x) => signs[x] ?? x).trim()
    const cue = { at: seconds(t[1], t[2]!, t[3]!, t[4]!), to: seconds(t[5], t[6]!, t[7]!, t[8]!), text }
    if (text && cue.to > cue.at) found.push(cue)
  }
  if (!found.length) throw new Problem('There are no captions in this file. Use a .vtt or .srt file.', 422)
  return found
}

export const clock = (at: number) => {
  const all = Math.floor(at)
  const rest = `${String(Math.floor(all / 60) % 60).padStart(all >= 3600 ? 2 : 1, '0')}:${String(all % 60).padStart(2, '0')}`
  return all >= 3600 ? `${Math.floor(all / 3600)}:${rest}` : rest
}
