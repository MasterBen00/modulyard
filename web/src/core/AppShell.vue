<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from './api'
import { useChooseCompany } from './choose'
import CommandMenu from './CommandMenu.vue'
import { formatMoment } from './format'
import HelperPanel from './helper/HelperPanel.vue'
import { iconOf, menu } from './menu'
import { webModules } from './modules'
import { switchOff } from './push'
import { opened } from './recents'
import { typesQuery } from './records/types'
import { can, forgetSession, me, demo } from './session'
import SideMenu from './SideMenu.vue'
import { titleOnly } from './ui/dialog'
import { attempt } from './ui/toast'

const route = useRoute()
const client = useQueryClient()
const router = useRouter()
const open = ref<'menu' | 'notes' | 'search' | null>(null)
const helping = ref(false)
const small = ref(localStorage.getItem('small-menu') === 'yes')
watch(small, (on) => localStorage.setItem('small-menu', on ? 'yes' : 'no'))
const always = webModules.flatMap((m) => m.always ? [m.always] : [])
const types = useQuery({ ...typesQuery, enabled: computed(() => !!me.value?.companyId) })
const sections = computed(() => menu(types.data.value ?? []))
interface Notes { unread: number; latest: { id: string; text: string; recordType: string | null; recordId: string | null; at: string; read: boolean }[] }
const held = useQuery({ queryKey: ['company-plan'], queryFn: () => get<{ heldText: string | null }>('/api/company/plan'), enabled: computed(() => !!me.value?.held && can('platform.company.edit')) })
const notes = useQuery({ queryKey: ['notes'], queryFn: () => get<Notes>('/api/notifications'), refetchInterval: 30_000, enabled: computed(() => !!me.value?.companyId) })

watch(() => route.fullPath, () => (open.value = null))
// Records tell their own name when they open.
watch([() => route.path, sections], () => {
  for (const s of sections.value) for (const l of s.links) if (l.to === route.path) opened(`${me.value?.userId} ${me.value?.companyId}`, { to: l.to, title: l.title, about: s.title })
}, { immediate: true })
async function showNotes(show: boolean) {
  open.value = show ? 'notes' : null
  if (show || !notes.data.value?.unread) return
  // They stay marked as new while the list is open.
  await attempt(() => post('/api/notifications/read'))
  client.setQueryData<Notes>(['notes'], (old) => old && { unread: 0, latest: old.latest.map((n) => ({ ...n, read: true })) })
}
const choose = useChooseCompany()
async function signOut() {
  await switchOff().catch(() => undefined)
  await attempt(() => post('/api/auth/sign-out'))
  forgetSession()
  me.value = null
  client.clear()
  await router.push('/sign-in')
}
const key = (event: KeyboardEvent) => {
  if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'k' && me.value?.companyId) { event.preventDefault(); open.value = 'search' }
}
onMounted(() => addEventListener('keydown', key))
onBeforeUnmount(() => removeEventListener('keydown', key))
</script>

<template>
  <a href="#content" class="panel sr-only z-50 px-4 py-2 focus:not-sr-only focus:absolute">Skip to content</a>
  <div class="min-h-dvh lg:grid" :class="small ? 'lg:grid-cols-[4rem_minmax(0,1fr)]' : 'lg:grid-cols-[16rem_minmax(0,1fr)]'">
    <aside class="sticky top-0 hidden h-dvh border-r border-line bg-page lg:block"><SideMenu :sections :small @search="open = 'search'" @choose="(id: string) => choose(id)" @sign-out="signOut" /></aside>
    <div class="min-w-0">
      <header class="sticky top-0 z-30 flex h-14 items-center gap-2 border-b border-line bg-panel/85 px-4 backdrop-blur-md sm:px-6">
        <UButton class="lg:hidden" color="neutral" variant="ghost" icon="i-lucide-menu" aria-label="Menu" @click="open = 'menu'" />
        <UButton class="-ml-2 hidden lg:inline-flex" color="neutral" variant="ghost" :icon="small ? 'i-lucide-panel-left-open' : 'i-lucide-panel-left-close'" :aria-label="small ? 'Widen the menu' : 'Narrow the menu'" @click="small = !small" />
        <button v-if="me?.companyId" type="button" class="flex h-9 w-full max-w-sm items-center lg:hidden gap-2 rounded-lg border border-line bg-raised/60 px-3 text-sm text-quiet transition-colors hover:border-edge" @click="open = 'search'">
          <UIcon name="i-lucide-search" class="size-4" /><span>Search</span>
        </button>
        <UButton v-if="me?.companyId && can('platform.helper.use')" class="ml-auto" color="neutral" variant="ghost" icon="i-lucide-sparkles" aria-label="AI helper" :aria-pressed="helping" @click="helping = !helping" />
        <UPopover v-if="me?.companyId" :open="open === 'notes'" :content="{ align: 'end' }" @update:open="showNotes">
          <UChip :show="!!notes.data.value?.unread" :text="(notes.data.value?.unread ?? 0) > 99 ? '99+' : notes.data.value?.unread" size="2xl" :class="!can('platform.helper.use') && 'ml-auto'"><UButton color="neutral" variant="ghost" icon="i-lucide-bell" :aria-label="notes.data.value?.unread ? `Alerts, ${notes.data.value.unread} new` : 'Alerts'" /></UChip>
          <template #content>
            <div class="max-h-[28rem] w-88 max-w-[92vw] overflow-y-auto text-sm">
              <h2 class="sticky top-0 border-b border-line bg-default px-4 py-3 font-semibold">Alerts</h2>
              <UEmpty v-if="!notes.data.value?.latest.length" icon="i-lucide-bell" title="Nothing new" variant="naked" />
              <component :is="n.recordType ? 'RouterLink' : 'div'" v-for="n in notes.data.value?.latest" :key="n.id" :to="`/r/${n.recordType}/${n.recordId}`" class="flex gap-3 border-b border-line px-4 py-3 last:border-0 hover:bg-raised">
                <UIcon :name="n.recordType ? iconOf(n.recordType) : 'i-lucide-info'" class="mt-0.5 size-4 shrink-0 text-quiet" />
                <span class="min-w-0 flex-1" :class="!n.read && 'font-medium'">{{ n.text }}<span class="block font-normal text-quiet">{{ formatMoment(n.at) }}</span></span>
                <span v-if="!n.read" class="mt-1.5 size-2 shrink-0 rounded-full bg-brand"><span class="sr-only">New</span></span>
              </component>
            </div>
          </template>
        </UPopover>
      </header>
      <p v-if="demo" role="status" class="border-b border-line bg-brand/10 px-4 py-2 text-center text-sm">This is a demo that everybody shares. It is put back every night, so do not type anything private.</p>
      <p v-if="me?.trialOf" role="status" class="flex flex-wrap items-center justify-center gap-x-3 gap-y-1 border-b border-line bg-brand/10 px-4 py-2 text-sm"><UIcon name="i-lucide-flask-conical" class="size-4 text-brand" />This is a copy to try things in. Nothing here is sent or changes the real company.<button type="button" class="link" @click="choose(me.trialOf.id, '/settings/what-if')">Back to {{ me.trialOf.name }}</button></p>
      <p v-if="me?.held" role="status" class="border-b border-line bg-warning/10 px-4 py-2 text-center text-sm"><UIcon name="i-lucide-pause" class="mr-1.5 inline-block size-4 align-[-3px] text-warning" />This company is on hold. You can look at everything, but nothing can be changed.<template v-if="held.data.value?.heldText"> {{ held.data.value.heldText }}</template></p>
      <main id="content" class="mx-auto max-w-7xl px-4 py-6 sm:px-6 lg:py-8"><RouterView :key="me?.companyId ?? ''" /></main>
    </div>
  </div>
  <USlideover :open="open === 'menu'" side="left" title="Menu" :content="titleOnly" :ui="{ content: 'max-w-72' }" @update:open="open = $event ? 'menu' : null">
    <template #content><SideMenu :sections @search="open = 'search'" @choose="(id: string) => choose(id)" @sign-out="signOut" /></template>
  </USlideover>
  <USlideover v-if="me?.companyId" v-model:open="helping" side="right" title="AI helper" :modal="false" :overlay="false" :dismissible="false" :content="titleOnly" :ui="{ content: 'max-w-md' }">
    <template #content><HelperPanel :key="me.companyId" @close="helping = false" /></template>
  </USlideover>
  <template v-if="me?.companyId"><component :is="a" v-for="(a, i) in always" :key="`${i} ${me.companyId}`" /></template>
  <CommandMenu v-if="open === 'search'" :sections :types="types.data.value ?? []" @close="open = null" />
</template>
