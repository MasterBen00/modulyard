import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

const EdiPanel = defineAsyncComponent(() => import('./EdiPanel.vue'))
const InsightPanel = defineAsyncComponent(() => import('./InsightPanel.vue'))

export default {
  key: 'sales',
  title: 'Sales',
  icon: 'i-lucide-handshake',
  order: 220,
  group: 'Sell',
  firstSteps: [
    { type: 'sales.quote', title: 'Send a quote', text: 'The customer can accept it online.' },
    { type: 'sales.order', title: 'Take an order', text: 'It leads to the delivery and the invoice.' },
  ],
  icons: {
    'sales.quote': 'i-lucide-file-signature',
    'sales.order': 'i-lucide-handshake',
    'sales.return': 'i-lucide-undo-2',
    'sales.export_invoice': 'i-lucide-ship',
    'sales.packing_list': 'i-lucide-package-open',
    'sales.contract': 'i-lucide-handshake',
    'sales.suggestion': 'i-lucide-lightbulb',
    'sales.round': 'i-lucide-route',
    'sales.visit': 'i-lucide-store',
    'sales.dealer': 'i-lucide-store',
    'sales.edi_partner': 'i-lucide-arrow-left-right',
    'sales.edi_message': 'i-lucide-file-code',
    'sales.dealer_stock': 'i-lucide-boxes',
    'sales.dealer_claim': 'i-lucide-receipt-text',
    'sales.build': 'i-lucide-blocks',
    'sales.team': 'i-lucide-users',
    'sales.area': 'i-lucide-map',
    'sales.target': 'i-lucide-target',
    'sales.offer': 'i-lucide-badge-percent',
    'sales.commission': 'i-lucide-hand-coins',
    'sales.commission_rule': 'i-lucide-percent',
    'sales.market_order': 'i-lucide-shopping-bag',
    'sales.market_item': 'i-lucide-tags',
  },
  panels: { 'sales.edi_message': EdiPanel, 'sales.quote': InsightPanel, 'sales.order': InsightPanel,
    'sales.contract': defineAsyncComponent(() => import('./ContractObligationsPanel.vue')), 'sales.market_order': defineAsyncComponent(() => import('./MarketOrderPanel.vue')) },
  links: [{ to: '/sales/exceptions', title: 'Order exceptions', icon: 'i-lucide-list-checks', permission: 'sales.order.view' }, { to: '/sales/files', title: 'Orders as files', icon: 'i-lucide-file-up', permission: 'sales.edi_message.view' }, { to: '/sales/marketplace', title: 'Marketplace', icon: 'i-lucide-shopping-bag', permission: 'sales.market_order.view' }, { to: '/sell', title: 'My round', icon: 'i-lucide-smartphone', permission: 'sales.visit.create' }, { to: '/sales/settings', title: 'Sales settings', icon: 'i-lucide-sliders-horizontal', permission: 'sales.settings.manage' }],
  routes: [{ path: '/sales/exceptions', component: () => import('./ExceptionsPage.vue') }, { path: '/sales/files', component: () => import('./EdiPage.vue') }, { path: '/sales/marketplace', component: () => import('./MarketplacePage.vue') }, { path: '/sell', meta: { full: true }, component: () => import('./RoadPage.vue') }, { path: '/sales/settings', component: () => import('./SettingsPage.vue') }],
} satisfies WebModule
