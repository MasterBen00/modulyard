<script setup lang="ts">
import type { DropdownMenuItem, NavigationMenuItem } from '@nuxt/ui'
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import type { Section } from './menu'
import { menuGroups } from './modules'
import { recentsOf } from './recents'
import { me } from './session'
import { applyTheme, currentTheme, type Theme } from './theme'

const props = defineProps<{ sections: Section[]; small?: boolean }>()
const emit = defineEmits<{ choose: [companyId: string]; signOut: []; search: [] }>()
const route = useRoute()
const here = (to: string) => route.path === to || route.path.startsWith(`${to}/`)

const all = computed(() => props.sections.flatMap((s) => s.links))
const recents = computed(() => recentsOf(`${me.value?.userId} ${me.value?.companyId}`)
  // Only what is still in the menu: a module may be off by now, or a role changed.
  .filter((r) => r.to !== route.path && all.value.some((l) => r.to === l.to || r.to.startsWith(`${l.to}/`))).slice(0, 4))

const RECENTS = 'Recents'
const open = ref<string[]>(localStorage.getItem('recents-closed') === 'yes' ? [] : [RECENTS])
watch(() => open.value.includes(RECENTS), (on) => localStorage.setItem('recents-closed', on ? 'no' : 'yes'))
const list = ref<HTMLElement>()
let unfolding = 0
// The module of the page on screen is open, also when somebody came here through the search.
watch([() => props.sections.find((s) => s.links.some((l) => here(l.to)))?.title, () => route.path], ([title]) => {
  if (title && !open.value.includes(title)) open.value = [...open.value, title]
  // Its pages need a moment to unfold.
  clearTimeout(unfolding)
  unfolding = window.setTimeout(() => list.value?.querySelector('[aria-current="page"]')?.scrollIntoView({ block: 'nearest' }), 300)
}, { immediate: true })
onBeforeUnmount(() => clearTimeout(unfolding))
watch(() => props.sections.length, (n) => { if (n && n < 5) open.value = [...new Set([...open.value, ...props.sections.map((s) => s.title)])] }, { immediate: true })

const badge = (s: Section) => { const n = s.badge?.() ?? 0; return n ? { label: n > 99 ? '99+' : String(n), color: 'primary' as const, variant: 'solid' as const, size: 'sm' as const } : undefined }
const items = computed<NavigationMenuItem[]>(() => [
  { label: 'Home', icon: 'i-lucide-house', to: '/', active: route.path === '/' },
  ...(recents.value.length ? [{ label: RECENTS, value: RECENTS, icon: 'i-lucide-history', children: recents.value.map((r) => ({ label: r.title, about: r.about, to: r.to, active: false })) }] : []),
  ...menuGroups.flatMap((group) => {
    const inside = props.sections.filter((s) => s.group === group)
    return inside.length ? [{ label: group, type: 'label' as const }, ...inside.map(item)] : []
  }),
])
function item(s: Section): NavigationMenuItem {
  const [only, ...more] = s.links
  // A module with a single page needs no group around it.
  if (only && !more.length) return { label: only.title, icon: s.icon, to: only.to, active: here(only.to), badge: badge(s) }
  return {
    label: s.title,
    value: s.title,
    badge: badge(s),
    icon: s.icon,
    active: props.small && s.links.some((l) => here(l.to)),
    children: s.links.map((l) => ({ label: l.title, icon: props.small ? l.icon : undefined, to: l.to, active: here(l.to) })),
  }
}
/** Dark words, grey icons, and a grey row for the page on screen. */
const look = {
  item: 'min-w-0',
  link: 'px-2.5 py-2 gap-3 text-ink before:rounded-lg hover:before:bg-raised',
  linkLeadingIcon: 'size-4.5 text-quiet group-hover:text-ink',
  linkTrailingIcon: 'size-4 text-quiet group-data-[state=open]:rotate-90',
  label: 'px-2.5 pt-5 pb-1.5 text-sm font-medium text-quiet',
  childList: 'ms-4.5 ps-3 border-line',
}
const companies = computed<DropdownMenuItem[][]>(() => [
  (me.value?.companies ?? []).map((c) => ({ label: c.name, icon: c.id === me.value?.companyId ? 'i-lucide-check' : 'i-lucide-building', onSelect: () => { if (c.id !== me.value?.companyId) emit('choose', c.id) } })),
  [{ label: 'New company', icon: 'i-lucide-plus', to: '/new-company' }],
])
const theme = ref(currentTheme())
const looks: [Theme, string, string][] = [['system', 'Same as this device', 'i-lucide-monitor'], ['light', 'Light', 'i-lucide-sun'], ['dark', 'Dark', 'i-lucide-moon']]
const person = computed<DropdownMenuItem[][]>(() => [
  [{ label: 'Your account', icon: 'i-lucide-user-round', to: '/settings/account' }],
  looks.map(([value, label, icon]) => ({ label, icon, type: 'checkbox' as const, checked: theme.value === value, onSelect: () => applyTheme((theme.value = value)) })),
  [{ label: 'Sign out', icon: 'i-lucide-log-out', onSelect: () => emit('signOut') }],
])
</script>

<template>
  <div class="flex h-full flex-col">
    <div class="flex h-14 shrink-0 items-center border-b border-line px-2">
      <UDropdownMenu :items="companies" :content="{ align: 'start' }" :ui="{ content: 'w-60' }">
        <button type="button" class="flex w-full items-center gap-2.5 rounded-lg p-2 text-left hover:bg-raised" :aria-label="`${me?.company?.name ?? 'Choose a company'}, company`">
          <img v-if="me?.company?.hasLogo" :src="`/api/company/logo?v=${me.company.version}`" alt="" class="size-7 shrink-0 rounded-md object-contain" />
          <span v-else aria-hidden="true" class="grid size-7 shrink-0 place-items-center rounded-md text-sm font-semibold text-white" :style="{ background: me?.company?.brandColor ?? '#0b6cff' }">{{ (me?.company?.name ?? 'M').charAt(0).toUpperCase() }}</span>
          <template v-if="!small"><span class="min-w-0 flex-1 truncate text-sm font-semibold">{{ me?.company?.name ?? 'Choose a company' }}</span><UIcon name="i-lucide-chevrons-up-down" class="size-4 shrink-0 text-quiet" /></template>
        </button>
      </UDropdownMenu>
    </div>
    <div v-if="me?.companyId" class="shrink-0 px-2 pt-3 pb-1">
      <button type="button" class="flex h-9 w-full items-center gap-3 rounded-lg border border-line bg-panel px-2.5 text-sm text-quiet shadow-xs transition-colors hover:border-edge" :class="small && 'justify-center'" :aria-label="small ? 'Quick search' : undefined" @click="emit('search')">
        <UIcon name="i-lucide-search" class="size-4.5 shrink-0" /><template v-if="!small"><span class="mr-auto">Quick search…</span><span class="hidden text-xs lg:inline">Ctrl <span class="text-ink">K</span></span></template>
      </button>
    </div>
    <nav ref="list" class="min-h-0 flex-1 overflow-y-auto p-2" aria-label="Main menu">
      <UNavigationMenu v-model="open" orientation="vertical" color="neutral" trailing-icon="i-lucide-chevron-right" :items :collapsed="small" tooltip popover :ui="small ? { link: 'justify-center' } : look">
        <template #item-label="{ item: i }">{{ i.label }}<span v-if="i.about" class="block truncate text-xs font-normal text-quiet">{{ i.about }}</span></template>
      </UNavigationMenu>
    </nav>
    <div class="shrink-0 border-t border-line p-2">
      <UDropdownMenu :items="person" :content="{ side: 'top', align: 'start' }" :ui="{ content: 'w-60' }">
        <button type="button" class="flex w-full items-center gap-2.5 rounded-lg p-2 text-left hover:bg-raised" :aria-label="`You: ${me?.name} ${me?.email}`">
          <UAvatar :alt="me?.name" size="xs" aria-hidden="true" />
          <span v-if="!small" class="min-w-0 flex-1 text-sm"><span class="block truncate font-medium">{{ me?.name }}</span><span class="block truncate text-quiet">{{ me?.email }}</span></span>
        </button>
      </UDropdownMenu>
    </div>
  </div>
</template>
