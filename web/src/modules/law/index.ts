import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'law',
  title: 'Law office',
  icon: 'i-lucide-scale',
  order: 358,
  group: 'Services',
  icons: { 'law.matter': 'i-lucide-scale', 'law.deadline_rule': 'i-lucide-calendar-clock', 'law.template': 'i-lucide-file-text' },
  firstSteps: [
    { type: 'law.matter', title: 'Add a matter', text: 'Start with a client, a lawyer and the opening checklist.' },
    { type: 'law.deadline_rule', title: 'Add a deadline rule', text: 'Set how to count days and when to warn the team.' },
    { type: 'law.template', title: 'Add a letter template', text: 'Write a letter you can use again.' },
  ],
  panels: { 'law.matter': defineAsyncComponent(() => import('./MatterPanel.vue')) },
  links: [
    { to: '/law/week', title: 'Court week', icon: 'i-lucide-calendar-range', permission: 'law.matter.view', first: true },
    { to: '/law/reconciliation', title: 'Compare client money', icon: 'i-lucide-landmark', permission: 'law.trust.reconcile' },
    { to: '/law/settings', title: 'Law office settings', icon: 'i-lucide-sliders-horizontal', permission: 'law.settings.manage' },
  ],
  routes: [
    { path: '/law/week', component: () => import('./WeekPage.vue') },
    { path: '/law/reconciliation', component: () => import('./ReconcilePage.vue') },
    { path: '/law/settings', component: () => import('./SettingsPage.vue') },
    { path: '/law-client/:company/:key', meta: { open: 'page' }, component: () => import('./ClientPage.vue') },
    { path: '/law-engagement/:company/:key', meta: { open: 'page' }, component: () => import('./EngagementPage.vue') },
  ],
} satisfies WebModule
