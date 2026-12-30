import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'storerooms',
  title: 'Storage for others',
  icon: 'i-lucide-warehouse',
  order: 360,
  group: 'Services',
  firstSteps: [
    { type: 'storerooms.house', title: 'Add your storage house', text: 'Its address, its hours, and the terms that renters sign.' },
    { type: 'storerooms.floor', title: 'Add a floor', text: 'Each floor gets its own plan.' },
    { type: 'storerooms.room', title: 'Add your rooms', text: 'Size, price and deposit, and where the room is on the plan.' },
  ],
  icons: {
    'storerooms.house': 'i-lucide-warehouse', 'storerooms.floor': 'i-lucide-layers', 'storerooms.room': 'i-lucide-door-closed', 'storerooms.contract': 'i-lucide-file-signature', 'storerooms.bill_run': 'i-lucide-receipt-text',
    'storerooms.goods': 'i-lucide-package', 'storerooms.store_order': 'i-lucide-package-open', 'storerooms.waiting': 'i-lucide-hourglass', 'storerooms.round': 'i-lucide-clipboard-check',
  },
  panels: {
    'storerooms.contract': defineAsyncComponent(() => import('./ContractPanel.vue')),
    'storerooms.house': defineAsyncComponent(() => import('./HousePanel.vue')),
    'storerooms.floor': defineAsyncComponent(() => import('./FloorPanel.vue')),
    'storerooms.goods': defineAsyncComponent(() => import('./GoodsPanel.vue')),
    'storerooms.store_order': defineAsyncComponent(() => import('./OrderPanel.vue')),
  },
  links: [
    { to: '/storage/today', title: 'Storage today', icon: 'i-lucide-warehouse', permission: 'storerooms.contract.view', first: true },
    { to: '/storage/plan', title: 'Plan of the rooms', icon: 'i-lucide-layout-grid', permission: 'storerooms.room.view', first: true },
  ],
  routes: [
    { path: '/storage/today', component: () => import('./TodayPage.vue') },
    { path: '/storage/plan', component: () => import('./PlanPage.vue') },
    { path: '/rent-a-room/:company', meta: { open: 'page' }, component: () => import('./RentPage.vue') },
    { path: '/my-storage/:company/:key', meta: { open: 'page' }, component: () => import('./MinePage.vue') },
  ],
} satisfies WebModule
