import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'repairs',
  title: 'Repair shop',
  icon: 'i-lucide-wrench',
  order: 336,
  group: 'Services',
  firstSteps: [
    { type: 'repairs.job', title: 'Take in a repair', text: 'The customer follows it with a link.', to: '/repairs/new' },
  ],
  icons: {
    'repairs.job': 'i-lucide-clipboard-list', 'repairs.device': 'i-lucide-smartphone', 'repairs.kind': 'i-lucide-shapes', 'repairs.fault': 'i-lucide-tags', 'repairs.work': 'i-lucide-timer', 'repairs.loaner': 'i-lucide-package', 'repairs.loan': 'i-lucide-arrow-left-right',
  },
  panels: {
    'repairs.job': defineAsyncComponent(() => import('./JobPanel.vue')),
    'repairs.device': defineAsyncComponent(() => import('./DevicePanel.vue')),
  },
  links: [
    { to: '/repairs/board', title: 'Board', icon: 'i-lucide-square-kanban', permission: 'repairs.job.view', first: true },
    { to: '/repairs/new', title: 'Take something in', icon: 'i-lucide-package-plus', permission: 'repairs.desk.work', first: true },
    { to: '/repairs/waiting', title: 'Waiting for customers', icon: 'i-lucide-hourglass', permission: 'repairs.desk.work', first: true },
    { to: '/repairs/parts', title: 'Missing parts', icon: 'i-lucide-package-search', permission: 'repairs.bench.work', first: true },
    { to: '/repairs/settings', title: 'Repair shop settings', icon: 'i-lucide-sliders-horizontal', permission: 'repairs.settings.manage' },
  ],
  routes: [
    { path: '/repairs/board', component: () => import('./BoardPage.vue') },
    { path: '/repairs/new', component: () => import('./IntakePage.vue') },
    { path: '/repairs/waiting', component: () => import('./WaitingPage.vue') },
    { path: '/repairs/parts', component: () => import('./PartsPage.vue') },
    { path: '/repairs/label/:job', component: () => import('./LabelPage.vue') },
    { path: '/repairs/scan/:number', component: () => import('./ScanPage.vue') },
    { path: '/repairs/settings', component: () => import('./SettingsPage.vue') },
    { path: '/repair/:company', meta: { open: 'page' }, component: () => import('./OpenShopPage.vue') },
    { path: '/repair/:company/:key', meta: { open: 'page' }, component: () => import('./OpenJobPage.vue') },
  ],
} satisfies WebModule
