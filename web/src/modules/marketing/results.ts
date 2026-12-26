import { queryOptions } from '@tanstack/vue-query'
import { get } from '../../core/api'
import { formatNumber } from '../../core/format'

export interface Counts { letter: string | null; people: number; sent: number; delivered: number; opened: number; clicked: number; replied: number; left: number; bounced: number; complained: number; waiting: number; notSent: number; unsure: number }
export interface Campaign {
  state: string; audience: string | null; timeZone: string; sendAt: string | null; startedAt: string | null; finishedAt: string | null; chooseAt: string | null; stopReason: string | null
  test: boolean; testBy: string | null; winner: string | null; subjects: Record<string, string>; all: Counts; versions: Counts[]; links: { id: string; letter: string; url: string; people: number; programs: number }[]
  leftOut: number; answers: number; leads: number; cost: string | null; note: string | null; income: string | null; incomeAbout: string
}

/** Looks again every few seconds while something is happening. */
export const campaignQuery = (id: string) => queryOptions({
  queryKey: ['marketing-campaign', id], queryFn: () => get<Campaign>(`/api/m/marketing/campaigns/${id}`),
  refetchInterval: (query) => (['SENDING', 'SCHEDULED'].includes(query.state.data?.state ?? '') ? 4000 : false),
})

export const percent = (part: number, all: number) => (all ? `${formatNumber((part * 100) / all, 1)}%` : '')

/** Why somebody is left out, in the order of the lists. */
export const reasons: Record<string, string> = {
  INCLUDED: 'Can get it', NO_PERMISSION: 'No permission recorded', NOT_CONFIRMED: 'Asked, not confirmed yet', LEFT: 'Left', TOPIC: 'Does not want this topic', BOUNCED: 'Mail came back before', COMPLAINED: 'Marked mail as spam', NO_ADDRESS: 'No email address', SAME_ADDRESS: 'Same address as another contact', ARCHIVED: 'Archived', CONTROL: 'Kept apart, to compare',
}
export const inOrder = (counts: Record<string, number>) => Object.keys(reasons).filter((r) => r !== 'INCLUDED' && counts[r]).map((r) => ({ reason: r, title: reasons[r]!, count: counts[r]! }))
