import { queryOptions, useQueryClient } from '@tanstack/vue-query'
import { get } from '../../core/api'
import { formatNumber } from '../../core/format'

export const api = '/api/m/documents'

export interface Folder { id: string; parentId: string | null; name: string; level: number; ownRulesOnly: boolean; mayEdit: boolean }
export interface Version { id: string; document: string; number: number; fileName: string; kind: string; size: number; note: string | null; person: string | null; at: string; textState: State; previewState: State }
export type State = 'WAITING' | 'READY' | 'NONE' | 'FAILED'
export interface About { level: number; mayEdit: boolean; mayShare: boolean; mayDecide: boolean; mayDelete: boolean; versions: Version[] }
export interface Hit { id: string; name: string; kind: string; state: string; folderId: string; folder: string | null; where: 'NAME' | 'TAG' | 'TEXT' | null; snippet: string | null }
export interface Rule { personId: string | null; roleId: string | null; everyone: boolean; level: number; name?: string; from?: string | null }
export interface AccessView { level: number; ownRulesOnly: boolean; owner: string | null; rules: Rule[]; people: { id: string; name: string; level: number; why: string[] }[]; roles: { id: string; name: string }[] }

export const LEVELS = [{ value: 1, title: 'Can open' }, { value: 2, title: 'Can change' }, { value: 3, title: 'Can manage' }]
export const levelTitle = (level: number) => LEVELS.find((l) => l.value === level)?.title ?? ''

export const STATES: Record<string, { title: string; color: 'neutral' | 'warning' | 'success' | 'error' }> = {
  DRAFT: { title: 'Draft', color: 'neutral' }, REVIEW: { title: 'In review', color: 'warning' }, APPROVED: { title: 'Approved', color: 'success' }, CHANGES: { title: 'Changes asked for', color: 'error' },
}

export const foldersQuery = queryOptions({ queryKey: ['documents', 'folders'], queryFn: () => get<Folder[]>(`${api}/folders`) })
export const aboutQuery = (id: string) => queryOptions({
  queryKey: ['documents', 'about', id], queryFn: () => get<About>(`${api}/${id}`), retry: false,
  // The preview and the text of a new file are made in the background.
  refetchInterval: (query) => (query.state.data?.versions[0] && [query.state.data.versions[0].previewState, query.state.data.versions[0].textState].includes('WAITING') ? 3000 : false),
})

/** After a change here: the record, its lists and every panel of documents show it. */
export function useRefresh() {
  const client = useQueryClient()
  return () => Promise.all(['record', 'list', 'side', 'more', 'documents'].map((key) => client.invalidateQueries({ queryKey: [key] })))
}

export function iconFor(kind: unknown): string {
  switch (kind) {
    case 'png': case 'jpg': case 'jpeg': case 'gif': case 'webp': case 'svg': return 'i-lucide-file-image'
    case 'xlsx': case 'xls': case 'csv': return 'i-lucide-file-spreadsheet'
    case 'pptx': case 'ppt': return 'i-lucide-presentation'
    case 'zip': return 'i-lucide-file-archive'
    default: return 'i-lucide-file-text'
  }
}

export type Look = 'PDF' | 'IMAGE' | 'TEXT' | 'WAITING' | 'FAILED' | 'NONE'
/** How a version can be shown on the page. */
export function lookOf(version: Pick<Version, 'kind' | 'previewState'>): Look {
  if (['docx', 'xlsx', 'pptx'].includes(version.kind)) return version.previewState === 'READY' ? 'PDF' : version.previewState === 'WAITING' ? 'WAITING' : 'FAILED'
  if (version.kind === 'pdf') return 'PDF'
  if (['png', 'jpg', 'jpeg', 'gif', 'webp'].includes(version.kind)) return 'IMAGE'
  return ['txt', 'md', 'csv', 'html', 'htm'].includes(version.kind) ? 'TEXT' : 'NONE'
}

export function sizeText(bytes: number): string {
  if (bytes < 1024) return `${formatNumber(bytes)} bytes`
  return bytes < 1024 * 1024 ? `${formatNumber(bytes / 1024, 0)} KB` : `${formatNumber(bytes / 1024 / 1024, 1)} MB`
}

/** The folder and all above it that the person can see, from the top. */
export function pathTo(folders: Folder[], id: string | null | undefined): Folder[] {
  const path: Folder[] = []
  for (let f = folders.find((x) => x.id === id); f && !path.includes(f); f = folders.find((x) => x.id === f!.parentId)) path.unshift(f)
  return path
}

/** All folders in the order of a tree, with how deep each one is. */
export function treeOf(folders: Folder[]): { folder: Folder; depth: number }[] {
  const below = Map.groupBy(folders, (f) => f.parentId)
  const walk = (parent: string | null, depth: number): { folder: Folder; depth: number }[] => (below.get(parent) ?? []).flatMap((folder) => [{ folder, depth }, ...walk(folder.id, depth + 1)])
  return walk(null, 0)
}

/** A place on the pages of a document that somebody fills in. Positions are parts of the page, from its top left corner. */
export interface SignBox { id?: string; email: string; kind: 'SIGNATURE' | 'NAME' | 'DATE' | 'TEXT' | 'TICK'; label: string | null; needed: boolean; page: number; x: number; y: number; width: number; height: number }
export const signKinds: Record<SignBox['kind'], string> = { SIGNATURE: 'Signature', NAME: 'Name', DATE: 'Date', TEXT: 'Text', TICK: 'Tick' }
