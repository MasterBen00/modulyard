import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'inventory',
  title: 'Stock',
  icon: 'i-lucide-warehouse',
  order: 300,
  group: 'Stock and supply',
  firstSteps: [
    { type: 'inventory.warehouse', title: 'Add a warehouse', text: 'The place where your stock is.' },
    { type: 'inventory.receipt', title: 'Bring in your stock', text: 'Write down what is there and what it cost.' },
  ],
  icons: {
    'inventory.receipt': 'i-lucide-package-open', 'inventory.delivery': 'i-lucide-truck', 'inventory.transfer': 'i-lucide-arrow-right-left', 'inventory.adjustment': 'i-lucide-diff',
    'inventory.stock_count': 'i-lucide-clipboard-check', 'inventory.landed_cost': 'i-lucide-ship', 'inventory.lot': 'i-lucide-layers', 'inventory.warehouse': 'i-lucide-warehouse', 'inventory.location': 'i-lucide-map-pin',
    'inventory.item_rule': 'i-lucide-list-filter', 'inventory.put_rule': 'i-lucide-signpost', 'inventory.reorder_rule': 'i-lucide-bell-ring', 'inventory.standard_cost': 'i-lucide-ruler', 'inventory.dock': 'i-lucide-door-open', 'inventory.package': 'i-lucide-package', 'inventory.dock_visit': 'i-lucide-calendar-clock',
  },
  panels: {
    'catalogue.item': defineAsyncComponent(() => import('./StockPanel.vue')),
    'inventory.lot': defineAsyncComponent(() => import('./LotPanel.vue')),
    'inventory.receipt': defineAsyncComponent(() => import('./ReceiptPanel.vue')), 'inventory.delivery': defineAsyncComponent(() => import('./DeliveryPanel.vue')), 'inventory.stock_count': defineAsyncComponent(() => import('./WorkPanel.vue')),
    'inventory.transfer': defineAsyncComponent(() => import('./TransferPanel.vue')),
  },
  links: [
    { to: '/warehouse', title: 'Warehouse on a phone', icon: 'i-lucide-smartphone', permission: 'inventory.stock.view' },
    { to: '/inventory/scan', title: 'Scan', icon: 'i-lucide-scan-barcode', permission: 'inventory.delivery.view' },
    { to: '/inventory/rounds', title: 'Picking rounds', icon: 'i-lucide-route', permission: 'inventory.round.pick' },
    { to: '/inventory/put-away', title: 'Put away', icon: 'i-lucide-package-check', permission: 'inventory.stock.view' },
    { to: '/inventory/docks', title: 'Loading doors', icon: 'i-lucide-truck', permission: 'inventory.dock_visit.view' },
    { to: '/inventory/labels', title: 'Print labels', icon: 'i-lucide-barcode', permission: 'catalogue.item.view' },
    { to: '/inventory/settings', title: 'Stock settings', icon: 'i-lucide-sliders-horizontal', permission: 'inventory.settings.manage' },
  ],
  routes: [
    { path: '/warehouse', meta: { full: true }, component: () => import('./WarehousePage.vue') },
    { path: '/inventory/scan/:type?/:id?', component: () => import('./ScanPage.vue') },
    { path: '/inventory/share/:item', component: () => import('./SharePage.vue') },
    { path: '/inventory/rounds', component: () => import('./RoundsPage.vue') },
    { path: '/inventory/rounds/:id', component: () => import('./RoundPage.vue') },
    { path: '/inventory/put-away', component: () => import('./PutAwayPage.vue') },
    { path: '/inventory/docks', component: () => import('./DocksPage.vue') },
    { path: '/inventory/docks/:id/load', component: () => import('./LoadPage.vue') },
    { path: '/inventory/deliveries/:id/labels', component: () => import('./ShippingLabelsPage.vue') },
    { path: '/inventory/labels', component: () => import('./LabelsPage.vue') },
    { path: '/inventory/settings', component: () => import('./SettingsPage.vue') },
  ],
} satisfies WebModule
