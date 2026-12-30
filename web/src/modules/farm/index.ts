import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'farm',
  title: 'Farm',
  icon: 'i-lucide-tractor',
  order: 357,
  group: 'Services',
  firstSteps: [
    { type: 'farm.field', title: 'Add your fields', text: 'Fields, greenhouses, pastures and barns, with their area. Then you see what is free.' },
    { type: 'farm.crop', title: 'Add a crop', text: 'With the days it needs and the usual work. Each planting then gets its tasks by itself.' },
    { type: 'farm.herd', title: 'Add your animals', text: 'As a group that you count, or with a card for each animal.' },
  ],
  icons: { 'farm.field': 'i-lucide-map', 'farm.crop': 'i-lucide-carrot', 'farm.product': 'i-lucide-spray-can', 'farm.planting': 'i-lucide-sprout', 'farm.task': 'i-lucide-notebook-pen', 'farm.harvest': 'i-lucide-wheat', 'farm.herd': 'i-lucide-fence', 'farm.animal': 'i-lucide-paw-print', 'farm.treatment': 'i-lucide-syringe', 'farm.gathered': 'i-lucide-egg' },
  panels: {
    'farm.planting': defineAsyncComponent(() => import('./PlantingPanel.vue')),
    'farm.field': defineAsyncComponent(() => import('./FieldPanel.vue')),
    'farm.task': defineAsyncComponent(() => import('./TaskPanel.vue')),
    'farm.harvest': defineAsyncComponent(() => import('./HarvestPanel.vue')),
    'farm.herd': defineAsyncComponent(() => import('./HerdPanel.vue')),
    'farm.animal': defineAsyncComponent(() => import('./AnimalPanel.vue')),
    'inventory.lot': defineAsyncComponent(() => import('./LotPanel.vue')),
  },
  links: [
    { to: '/farm/today', title: 'Farm today', icon: 'i-lucide-tractor', permission: 'farm.field.view', first: true },
    { to: '/farm/year', title: 'Fields through the year', icon: 'i-lucide-calendar-range', permission: 'farm.field.view', first: true },
    { to: '/farm/settings', title: 'Farm settings', icon: 'i-lucide-sliders-horizontal', permission: 'farm.settings.manage' },
  ],
  routes: [
    { path: '/farm/today', component: () => import('./TodayPage.vue') },
    { path: '/farm/year', component: () => import('./YearPage.vue') },
    { path: '/farm/settings', component: () => import('./SettingsPage.vue') },
    { path: '/from-the-farm/:company/:key', meta: { open: 'page' }, component: () => import('./TracePage.vue') },
  ],
} satisfies WebModule
