import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'purchasing',
  title: 'Purchasing',
  icon: 'i-lucide-shopping-basket',
  order: 250,
  group: 'Stock and supply',
  firstSteps: [
    { type: 'purchasing.order', title: 'Order from a supplier', text: 'Receive the goods and the bill against it.' },
  ],
  icons: {
    'purchasing.request': 'i-lucide-hand',
    'purchasing.quote_request': 'i-lucide-messages-square',
    'purchasing.supplier_quote': 'i-lucide-file-question-mark',
    'purchasing.order': 'i-lucide-shopping-basket',
    'purchasing.service_receipt': 'i-lucide-badge-check',
    'purchasing.agreement': 'i-lucide-handshake',
    'purchasing.tender': 'i-lucide-gavel',
    'purchasing.shipment': 'i-lucide-ship',
    'purchasing.supplier_price': 'i-lucide-tags',
    'purchasing.supplier_paper': 'i-lucide-file-badge',
    'purchasing.application': 'i-lucide-user-round-plus',
  },
  panels: {
    'purchasing.shipment': defineAsyncComponent(() => import('./ShipmentPanel.vue')),
    'catalogue.item': defineAsyncComponent(() => import('./OffersPanel.vue')),
    'projects.project': defineAsyncComponent(() => import('./BoughtForPanel.vue')), 'assets.asset': defineAsyncComponent(() => import('./BoughtForPanel.vue')), 'sales.order': defineAsyncComponent(() => import('./BoughtForPanel.vue')),
    'accounting.bill': defineAsyncComponent(() => import('./MatchPanel.vue')), 'purchasing.quote_request': defineAsyncComponent(() => import('./ComparePanel.vue')), 'purchasing.tender': defineAsyncComponent(() => import('./TenderPanel.vue')) },
  links: [
    { to: '/purchasing/supplier-close', title: 'Supplier follow-up', icon: 'i-lucide-list-checks', permission: 'purchasing.order.view' },
    { to: '/purchasing/supplier-list', title: "Supplier's price list", icon: 'i-lucide-file-spreadsheet', permission: 'purchasing.supplier_price.create' },
    { to: '/purchasing/low', title: 'Running low', icon: 'i-lucide-trending-down', permission: 'purchasing.order.create' },
    { to: '/purchasing/settings', title: 'Purchasing settings', icon: 'i-lucide-sliders-horizontal', permission: 'purchasing.settings.manage' },
  ],
  routes: [
    { path: '/purchasing/supplier-close', component: () => import('./SupplierClosePage.vue') },
    { path: '/purchasing/supplier-list', component: () => import('./SupplierListPage.vue') },
    { path: '/suppliers/:company', meta: { open: 'page' }, component: () => import('./SignUpPage.vue') },
    { path: '/purchasing/low', component: () => import('./LowPage.vue') },
    { path: '/purchasing/compare/:id', component: () => import('./ComparePage.vue') },
    { path: '/purchasing/settings', component: () => import('./SettingsPage.vue') },
  ],
} satisfies WebModule
