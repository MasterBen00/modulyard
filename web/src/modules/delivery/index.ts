import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

const source = defineAsyncComponent(() => import('./SourcePanel.vue'))
const courierPosting = defineAsyncComponent(() => import('./CourierPostingPanel.vue'))

export default {
  key: 'delivery',
  title: 'Delivery',
  icon: 'i-lucide-truck',
  order: 330,
  group: 'Stock and supply',
  firstSteps: [
    { type: 'delivery.driver', title: 'Add a driver', text: 'They get their route on the phone.' },
    { type: 'delivery.job', title: 'Plan a delivery', text: 'Put it on the route of a driver.' },
  ],
  icons: {
    'delivery.job': 'i-lucide-package', 'delivery.hub': 'i-lucide-warehouse', 'delivery.merchant': 'i-lucide-store', 'delivery.payout': 'i-lucide-hand-coins', 'delivery.bag': 'i-lucide-shopping-bag', 'delivery.hub_trip': 'i-lucide-truck', 'delivery.route': 'i-lucide-route', 'delivery.driver': 'i-lucide-id-card', 'delivery.courier': 'i-lucide-package-open', 'delivery.vehicle': 'i-lucide-truck', 'delivery.vehicle_check': 'i-lucide-clipboard-check', 'delivery.area': 'i-lucide-map-pinned', 'delivery.reason': 'i-lucide-circle-question-mark', 'delivery.handover': 'i-lucide-hand-coins', 'delivery.claim': 'i-lucide-package-x', 'delivery.pay_rate': 'i-lucide-banknote',
  },
  panels: {
    'delivery.handover': courierPosting, 'delivery.payout': courierPosting, 'delivery.claim': courierPosting,
    'delivery.merchant': defineAsyncComponent(() => import('./MerchantPanel.vue')), 'delivery.bag': defineAsyncComponent(() => import('./BagPanel.vue')), 'delivery.hub_trip': defineAsyncComponent(() => import('./HubTripPanel.vue')),
    'delivery.job': defineAsyncComponent(() => import('./JobPanel.vue')), 'delivery.courier': defineAsyncComponent(() => import('./CourierAccount.vue')), 'delivery.route': defineAsyncComponent(() => import('./RoutePanel.vue')),
    'inventory.delivery': source, 'inventory.transfer': source, 'sales.order': source, 'sales.return': source,
  },
  links: [
    { to: '/delivery/board', title: 'Dispatch board', icon: 'i-lucide-map', permission: 'delivery.plan', first: true },
    { to: '/delivery/exceptions', title: 'Dispatch exceptions', icon: 'i-lucide-list-checks', permission: 'delivery.plan' },
    { to: '/driver', title: 'My route', icon: 'i-lucide-steering-wheel', permission: 'delivery.drive.view', first: true },
    { to: '/delivery/hub', title: 'Scan at a hub', icon: 'i-lucide-scan-barcode', permission: 'delivery.hub.work' },
    { to: '/delivery/cash', title: 'Driver cash', icon: 'i-lucide-banknote', permission: 'delivery.cash.manage' },
    { to: '/delivery/settings', title: 'Delivery settings', icon: 'i-lucide-sliders-horizontal', permission: 'delivery.settings.manage' },
  ],
  routes: [
    { path: '/delivery/board', component: () => import('./BoardPage.vue') },
    { path: '/delivery/exceptions', component: () => import('./ExceptionsPage.vue') },
    { path: '/delivery/hub', component: () => import('./HubPage.vue') },
    { path: '/delivery/labels', component: () => import('./ParcelLabelsPage.vue') },
    { path: '/delivery/cash', component: () => import('./CashPage.vue') },
    { path: '/delivery/settings', component: () => import('./SettingsPage.vue') },
    { path: '/driver', meta: { full: true }, component: () => import('./DrivePage.vue') },
    { path: '/open/delivery/:token', meta: { open: 'page' }, component: () => import('./OpenTrackPage.vue') },
  ],
} satisfies WebModule
