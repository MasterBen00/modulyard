import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'laundry',
  title: 'Laundry',
  icon: 'i-lucide-washing-machine',
  order: 359,
  group: 'Services',
  firstSteps: [
    { type: 'laundry.rate', title: 'Add your prices', text: 'Put a price on a piece or a kilo of laundry.' },
    { type: 'laundry.program', title: 'Add your machine programs', text: 'Write down the temperature and what each program uses.' },
    { type: 'laundry.window', title: 'Set collection windows', text: 'Choose when the driver can collect and how many stops fit.' },
    { type: 'laundry.contract', title: 'Add a linen contract', text: 'Keep a count of linen at a customer and bill each month.' },
  ],
  icons: {
    'laundry.rate': 'i-lucide-list', 'laundry.ticket': 'i-lucide-receipt-text', 'laundry.piece': 'i-lucide-tag', 'laundry.prepaid': 'i-lucide-wallet',
    'laundry.program': 'i-lucide-settings', 'laundry.load': 'i-lucide-washing-machine', 'laundry.claim': 'i-lucide-file-warning', 'laundry.window': 'i-lucide-calendar-clock',
    'laundry.round': 'i-lucide-truck', 'laundry.stop': 'i-lucide-map-pin', 'laundry.contract': 'i-lucide-scroll-text', 'laundry.linen': 'i-lucide-package',
  },
  pictures: ['laundry.piece'],
  panels: {
    'laundry.ticket': defineAsyncComponent(() => import('./OrderPanel.vue')),
    'laundry.claim': defineAsyncComponent(() => import('./ClaimPanel.vue')),
    'laundry.load': defineAsyncComponent(() => import('./LoadPanel.vue')),
    'laundry.contract': defineAsyncComponent(() => import('./LinenPanel.vue')),
  },
  links: [
    { to: '/laundry/counter', title: 'Laundry counter', icon: 'i-lucide-receipt-text', permission: 'laundry.counter.work', first: true },
    { to: '/laundry/scan', title: 'Scan laundry', icon: 'i-lucide-scan-line', permission: 'laundry.floor.work', first: true },
    { to: '/laundry/rounds', title: 'Plan laundry rounds', icon: 'i-lucide-calendar-range', permission: 'laundry.counter.work', first: true },
    { to: '/laundry/drive', title: 'Driver stops', icon: 'i-lucide-truck', permission: 'laundry.round.drive', first: true },
    { to: '/laundry/packages', title: 'Sell a laundry package', icon: 'i-lucide-wallet', permission: 'laundry.money.record' },
    { to: '/laundry/settings', title: 'Laundry settings', icon: 'i-lucide-sliders-horizontal', permission: 'laundry.settings.manage' },
  ],
  routes: [
    { path: '/laundry/counter', component: () => import('./CounterPage.vue') },
    { path: '/laundry/take', component: () => import('./TakePage.vue') },
    { path: '/laundry/scan', component: () => import('./ScanPage.vue') },
    { path: '/laundry/load', component: () => import('./LoadPage.vue') },
    { path: '/laundry/rounds', component: () => import('./RoundPage.vue') },
    { path: '/laundry/drive', component: () => import('./RoundPage.vue') },
    { path: '/laundry/packages', component: () => import('./PackagePage.vue') },
    { path: '/laundry/settings', component: () => import('./SettingsPage.vue') },
    { path: '/laundry-order/:company/:key', meta: { open: 'page' }, component: () => import('./OpenOrderPage.vue') },
    { path: '/laundry-book/:company/:key', meta: { open: 'page' }, component: () => import('./OpenBookPage.vue') },
  ],
} satisfies WebModule
