import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

const proof = defineAsyncComponent(() => import('./ProofPanel.vue'))
const cases = defineAsyncComponent(() => import('./CasePanel.vue'))

export default {
  key: 'risk',
  title: 'Risk and compliance',
  icon: 'i-lucide-shield-check',
  order: 520,
  group: 'Money and control',
  firstSteps: [
    { type: 'risk.risk', title: 'Write down a risk', text: 'What can go wrong, and who watches it.' },
  ],
  icons: {
    'risk.paper': 'i-lucide-file-check', 'risk.room': 'i-lucide-door-open', 'risk.plan': 'i-lucide-flame', 'risk.concern': 'i-lucide-mail-warning', 'risk.drill': 'i-lucide-timer', 'risk.substance': 'i-lucide-flask-conical', 'risk.processing': 'i-lucide-book-user', 'risk.data_request': 'i-lucide-user-round-search', 'risk.breach': 'i-lucide-shield-alert', 'risk.gear': 'i-lucide-hard-hat', 'risk.exception': 'i-lucide-git-branch', 'risk.reading': 'i-lucide-leaf',
    'risk.incident': 'i-lucide-siren', 'risk.task': 'i-lucide-calendar-check', 'risk.inspection': 'i-lucide-clipboard-check', 'risk.action': 'i-lucide-list-todo', 'risk.licence': 'i-lucide-badge-check', 'risk.requirement': 'i-lucide-scale',
    'risk.duty': 'i-lucide-calendar-sync', 'risk.risk': 'i-lucide-triangle-alert', 'risk.control': 'i-lucide-shield', 'risk.audit': 'i-lucide-search-check', 'risk.finding': 'i-lucide-flag', 'risk.checklist': 'i-lucide-list-checks',
  },
  panels: {
    'risk.room': defineAsyncComponent(() => import('./RoomPanel.vue')),
    'risk.concern': defineAsyncComponent(() => import('./ConcernPanel.vue')),
    'risk.requirement': cases, 'risk.incident': cases, 'risk.finding': cases, 'risk.control': proof,
    'risk.licence': defineAsyncComponent(() => import('./LicencePanel.vue')), 'risk.task': defineAsyncComponent(() => import('./TaskPanel.vue')), 'risk.inspection': defineAsyncComponent(() => import('./InspectionPanel.vue')),
    'risk.action': defineAsyncComponent(() => import('./ActionPanel.vue')), 'risk.risk': defineAsyncComponent(() => import('./RiskPanel.vue')), 'risk.audit': defineAsyncComponent(() => import('./AuditPanel.vue')),
  },
  links: [
    { to: '/inspect', title: 'My inspections', icon: 'i-lucide-smartphone', permission: 'risk.inspection.edit', first: true },
    { to: '/risk/map', title: 'Risk map', icon: 'i-lucide-grid-3x3', permission: 'risk.risk.view', first: true },
    { to: '/risk/sets', title: 'Sets of requirements', icon: 'i-lucide-library', permission: 'risk.settings.manage' },
    { to: '/risk/settings', title: 'Risk settings', icon: 'i-lucide-sliders-horizontal', permission: 'risk.settings.manage' },
  ],
  routes: [
    { path: '/inspect', meta: { full: true }, component: () => import('./InspectPage.vue') },
    { path: '/auditor/:token', meta: { open: 'page' }, component: () => import('./AuditorPage.vue') },
    { path: '/concerns/:company', meta: { open: 'page' }, component: () => import('./ConcernPage.vue') },
    { path: '/risk/map', component: () => import('./MapPage.vue') },
    { path: '/risk/sets', component: () => import('./SetsPage.vue') },
    { path: '/risk/settings', component: () => import('./SettingsPage.vue') },
  ],
} satisfies WebModule
