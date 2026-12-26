import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'
import ChatLive from './ChatLive.vue'
import { waiting } from './live'

export default {
  key: 'chat',
  title: 'Team chat',
  icon: 'i-lucide-messages-square',
  order: 90,
  group: 'Work together',
  // The first is no record type. Alerts carry it, so they get this icon.
  icons: { 'chat.channel': 'i-lucide-messages-square', 'chat.note': 'i-lucide-sticky-note', 'chat.news': 'i-lucide-newspaper', 'chat.story': 'i-lucide-newspaper', 'chat.keep_rule': 'i-lucide-timer', 'chat.hold': 'i-lucide-lock', 'chat.evidence': 'i-lucide-scale' },
  panels: { 'chat.evidence': defineAsyncComponent(() => import('./EvidencePanel.vue')), 'chat.news': defineAsyncComponent(() => import('./ReadersPanel.vue')), '*': defineAsyncComponent(() => import('./RecordPanel.vue')) },
  links: [
    { to: '/chat', title: 'Chat', icon: 'i-lucide-messages-square', permission: 'chat.message.create', first: true },
    { to: '/news', title: 'News', icon: 'i-lucide-newspaper', permission: 'chat.message.create', first: true },
    { to: '/colleagues', title: 'Colleagues', icon: 'i-lucide-contact', permission: 'chat.message.create', first: true },
  ],
  routes: [
    { path: '/news', component: () => import('./NewsPage.vue') },
    { path: '/colleagues', component: () => import('./ColleaguesPage.vue') },
    { path: '/r/chat.story/:id', redirect: '/news' },
    { path: '/chat/:id?', component: () => import('./ChatPage.vue') },
    { path: '/r/chat.channel/:id', redirect: (to) => `/chat/${to.params.id as string}` },
  ],
  badge: () => waiting.value,
  always: ChatLive,
} satisfies WebModule
