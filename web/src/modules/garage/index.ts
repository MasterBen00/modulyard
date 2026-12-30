import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'garage',
  title: 'Car workshop',
  icon: 'i-lucide-car',
  order: 356,
  group: 'Services',
  firstSteps: [
    { type: 'garage.bay', title: 'Add your lifts', text: 'Every lift and every place on the floor. Then the plan shows what is free, and customers book only free time.' },
    { type: 'garage.sheet', title: 'Make a sheet for checks', text: 'What you look at in each car, with the limits. Or take ours in the settings.' },
    { type: 'garage.courtesy', title: 'Add a courtesy car', text: 'For customers who need a car while theirs is here.' },
  ],
  icons: { 'garage.bay': 'i-lucide-warehouse', 'garage.sheet': 'i-lucide-list-checks', 'garage.vehicle': 'i-lucide-car-front', 'garage.check_up': 'i-lucide-clipboard-check', 'garage.later': 'i-lucide-history', 'garage.tyres': 'i-lucide-circle-dot', 'garage.courtesy': 'i-lucide-key-round', 'garage.drive': 'i-lucide-file-signature' },
  panels: {
    'garage.vehicle': defineAsyncComponent(() => import('./CarPanel.vue')),
    'garage.check_up': defineAsyncComponent(() => import('./CheckPanel.vue')),
    'garage.tyres': defineAsyncComponent(() => import('./TyresPanel.vue')),
    'garage.drive': defineAsyncComponent(() => import('./DrivePanel.vue')),
    'garage.later': defineAsyncComponent(() => import('./LaterPanel.vue')),
    'repairs.job': defineAsyncComponent(() => import('./JobPanel.vue')),
    'repairs.device': defineAsyncComponent(() => import('./DevicePanel.vue')),
  },
  links: [
    { to: '/garage/today', title: 'Workshop today', icon: 'i-lucide-car', permission: 'garage.check_up.view', first: true },
    { to: '/garage/plan', title: 'Plan of the lifts', icon: 'i-lucide-calendar-range', permission: 'garage.check_up.view', first: true },
    { to: '/garage/settings', title: 'Car workshop settings', icon: 'i-lucide-sliders-horizontal', permission: 'garage.settings.manage' },
  ],
  routes: [
    { path: '/garage/today', component: () => import('./TodayPage.vue') },
    { path: '/garage/plan', component: () => import('./PlanPage.vue') },
    { path: '/garage/check/:id', component: () => import('./CheckPage.vue') },
    { path: '/garage/settings', component: () => import('./SettingsPage.vue') },
    { path: '/book-a-visit/:company', meta: { open: 'page' }, component: () => import('./BookPage.vue') },
    { path: '/car/:company/:key', meta: { open: 'page' }, component: () => import('./CarPage.vue') },
  ],
} satisfies WebModule
