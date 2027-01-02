import { menuGroups, webModules, type MenuGroup } from './modules'
import type { RecordType } from './records/types'
import { can, uses } from './session'

export interface Link { to: string; title: string; icon: string }
export interface Section { title: string; group: MenuGroup; icon: string; links: Link[]; badge?: () => number }

const icons = Object.assign({}, ...webModules.map((m) => m.icons)) as Record<string, string>
/** The icon a module gave to one of its record types. */
export const iconOf = (type: string) => icons[type] ?? 'i-lucide-file-text'

const place = (list: Record<string, string> | undefined, key: string) => (Object.keys(list ?? {}).indexOf(key) + 1) || 999

/** Built from the modules in this app and what the person may see. */
export function menu(types: RecordType[]): Section[] {
  const mine = types.filter((t) => t.key.startsWith('own.')).map((t) => ({ to: `/r/${t.key}`, title: t.pluralTitle, icon: t.icon ? `i-lucide-${t.icon}` : iconOf(t.key) }))
  return [...(mine.length ? [{ title: 'Your own records', group: 'Your own' as const, icon: 'i-lucide-shapes', links: mine }] : []), ...webModules.map((module) => {
    const own = (uses(module.key) ? module.links ?? [] : []).filter((l) => !l.permission || can(l.permission))
    return {
      title: module.title,
      group: module.group ?? 'Your own' as const,
      icon: module.icon,
      badge: module.badge,
      links: [
        ...own.filter((l) => l.first),
        // In the order the module lists its icons, so the main record comes first.
        ...types.filter((t) => t.key.startsWith(`${module.key}.`)).sort((a, b) => place(module.icons, a.key) - place(module.icons, b.key)).map((t) => ({ to: `/r/${t.key}`, title: t.pluralTitle, icon: iconOf(t.key) })),
        ...own.filter((l) => !l.first),
      ],
    }
  }).filter((section) => section.links.length)].sort((a, b) => menuGroups.indexOf(a.group) - menuGroups.indexOf(b.group))
}
