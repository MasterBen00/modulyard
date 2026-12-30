import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'manufacturing',
  title: 'Manufacturing',
  icon: 'i-lucide-factory',
  order: 320,
  group: 'Stock and supply',
  firstSteps: [
    { type: 'manufacturing.material_list', title: 'Say what a product is made of', text: 'The parts and the steps.' },
    { type: 'manufacturing.order', title: 'Plan a production order', text: 'It takes the parts and makes the product.' },
  ],
  icons: {
    'manufacturing.order': 'i-lucide-hammer', 'manufacturing.outside': 'i-lucide-truck', 'manufacturing.ingredient': 'i-lucide-wheat', 'manufacturing.work_order': 'i-lucide-list-ordered', 'manufacturing.material_list': 'i-lucide-list-tree', 'manufacturing.work_centre': 'i-lucide-cog',
    'manufacturing.stop': 'i-lucide-octagon-pause', 'manufacturing.maintenance_window': 'i-lucide-wrench', 'manufacturing.problem': 'i-lucide-siren', 'manufacturing.scrap_reason': 'i-lucide-trash-2', 'manufacturing.quality_plan': 'i-lucide-clipboard-list', 'manufacturing.quality_check': 'i-lucide-badge-check', 'manufacturing.gauge': 'i-lucide-ruler', 'manufacturing.engineering_change': 'i-lucide-git-compare-arrows', 'manufacturing.calibration': 'i-lucide-scale',
  },
  panels: {
    'manufacturing.outside': defineAsyncComponent(() => import('./OutsidePanel.vue')),
    'manufacturing.quality_plan': defineAsyncComponent(() => import('./ChartsPanel.vue')),
    'manufacturing.order': defineAsyncComponent(() => import('./OrderPanel.vue')), 'manufacturing.material_list': defineAsyncComponent(() => import('./ListPanel.vue')),
    'manufacturing.engineering_change': defineAsyncComponent(() => import('./ChangePanel.vue')),
    'manufacturing.quality_check': defineAsyncComponent(() => import('./CheckPanel.vue')), 'manufacturing.work_order': defineAsyncComponent(() => import('./WorkPanel.vue')),
  },
  links: [
    { to: '/manufacturing/floor', title: 'Floor', icon: 'i-lucide-play', permission: 'manufacturing.floor.create', first: true },
    { to: '/manufacturing/to-make', title: 'What to make', icon: 'i-lucide-list-plus', permission: 'manufacturing.order.create' },
    { to: '/manufacturing/bundle', title: 'Bundles', icon: 'i-lucide-boxes', permission: 'manufacturing.floor.create' },
    { to: '/manufacturing/sizes', title: 'Sizes and colours', icon: 'i-lucide-shirt', permission: 'manufacturing.order.create' },
    { to: '/manufacturing/schedule', title: 'Schedule', icon: 'i-lucide-chart-gantt', permission: 'manufacturing.order.view' },
    { to: '/manufacturing/machines', title: 'Machines', icon: 'i-lucide-gauge', permission: 'manufacturing.stop.view' },
    { to: '/manufacturing/planning', title: 'Material planning', icon: 'i-lucide-calendar-clock', permission: 'manufacturing.order.create' },
    { to: '/manufacturing/settings', title: 'Production settings', icon: 'i-lucide-sliders-horizontal', permission: 'manufacturing.settings.manage' },
  ],
  routes: [
    { path: '/manufacturing/floor', component: () => import('./FloorPage.vue') },
    { path: '/manufacturing/floor/:id', component: () => import('./JobPage.vue') },
    { path: '/manufacturing/to-make', component: () => import('./MakePage.vue') },
    { path: '/manufacturing/bundle/:code?', component: () => import('./BundlePage.vue') },
    { path: '/manufacturing/tickets/:id', component: () => import('./TicketsPage.vue') },
    { path: '/manufacturing/sizes', component: () => import('./GridPage.vue') },
    { path: '/manufacturing/schedule', component: () => import('./SchedulePage.vue') },
    { path: '/manufacturing/machines', component: () => import('./MachinesPage.vue') },
    { path: '/manufacturing/planning', component: () => import('./PlanPage.vue') },
    { path: '/manufacturing/settings', component: () => import('./SettingsPage.vue') },
  ],
} satisfies WebModule
