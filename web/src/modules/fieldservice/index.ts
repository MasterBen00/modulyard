import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'fieldservice',
  title: 'Field service',
  icon: 'i-lucide-van',
  order: 337,
  group: 'Services',
  firstSteps: [
    { type: 'fieldservice.worker', title: 'Add who goes to customers', text: 'With their skills and hours, so free times fit.' },
    { type: 'fieldservice.visit', title: 'Write down the first visit', text: 'Then plan it on the board.' },
  ],
  icons: {
    'fieldservice.visit': 'i-lucide-calendar-check', 'fieldservice.site': 'i-lucide-map-pin-house', 'fieldservice.equipment': 'i-lucide-heater', 'fieldservice.plan': 'i-lucide-calendar-sync', 'fieldservice.worker': 'i-lucide-hard-hat', 'fieldservice.kind': 'i-lucide-shapes',
  },
  panels: {
    'fieldservice.visit': defineAsyncComponent(() => import('./VisitPanel.vue')),
    'fieldservice.site': defineAsyncComponent(() => import('./SitePanel.vue')),
    'fieldservice.plan': defineAsyncComponent(() => import('./PlanPanel.vue')),
  },
  links: [
    { to: '/fieldservice/board', title: 'Planning board', icon: 'i-lucide-calendar-range', permission: 'fieldservice.desk.work', first: true },
    { to: '/fieldservice/day', title: 'My visits', icon: 'i-lucide-route', permission: 'fieldservice.visits.work', first: true },
    { to: '/fieldservice/settings', title: 'Field service settings', icon: 'i-lucide-sliders-horizontal', permission: 'fieldservice.settings.manage' },
  ],
  routes: [
    { path: '/fieldservice/board', component: () => import('./BoardPage.vue') },
    { path: '/fieldservice/day', component: () => import('./MyDayPage.vue') },
    { path: '/fieldservice/visit/:id', component: () => import('./DoVisitPage.vue') },
    { path: '/fieldservice/settings', component: () => import('./SettingsPage.vue') },
    { path: '/service/:company', meta: { open: 'page' }, component: () => import('./OpenServicePage.vue') },
    { path: '/visit/:company/:key', meta: { open: 'page' }, component: () => import('./OpenVisitPage.vue') },
  ],
} satisfies WebModule
