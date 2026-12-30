import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'pos',
  title: 'Point of sale',
  icon: 'i-lucide-store',
  order: 230,
  group: 'Sell',
  firstSteps: [
    { type: 'pos.till', title: 'Set up a till', text: 'One for each place where you sell.' },
  ],
  icons: {
    'pos.sale': 'i-lucide-receipt', 'pos.card_payment': 'i-lucide-nfc', 'pos.shift': 'i-lucide-clock-4', 'pos.cash_move': 'i-lucide-arrow-left-right', 'pos.till': 'i-lucide-monitor', 'pos.shop_rules': 'i-lucide-building-2', 'pos.assortment': 'i-lucide-list-checks', 'pos.cashier': 'i-lucide-id-card', 'pos.method': 'i-lucide-credit-card',
    'pos.coupon': 'i-lucide-ticket-percent', 'pos.gift_card': 'i-lucide-gift', 'pos.goal': 'i-lucide-target', 'pos.recipe': 'i-lucide-chef-hat', 'pos.reason': 'i-lucide-list', 'pos.favourite': 'i-lucide-star', 'pos.loyalty_level': 'i-lucide-medal', 'pos.loyalty_reward': 'i-lucide-party-popper', 'pos.table': 'i-lucide-armchair', 'pos.station': 'i-lucide-chef-hat', 'pos.menu_part': 'i-lucide-book-open-text',
  },
  panels: { 'pos.shift': defineAsyncComponent(() => import('./ShiftPanel.vue')), 'contacts.contact': defineAsyncComponent(() => import('./LoyaltyPanel.vue')) },
  links: [
    { to: '/till', title: 'Open the till', icon: 'i-lucide-scan-barcode', permission: 'pos.sell', first: true },
    { to: '/pos/settlement', title: 'Shift settlement', icon: 'i-lucide-scale', permission: 'pos.shift.view' },
    { to: '/pos/stock-pending', title: 'Till stock exceptions', icon: 'i-lucide-package-search', permission: 'pos.sale.view' },
    { to: '/kitchen', title: 'Kitchen screen', icon: 'i-lucide-chef-hat', permission: 'pos.kitchen.use' },
    { to: '/pos/floor', title: 'Floor plan', icon: 'i-lucide-layout-dashboard', permission: 'pos.table.edit' },
    { to: '/pos/settings', title: 'Till settings', icon: 'i-lucide-sliders-horizontal', permission: 'pos.settings.manage' },
  ],
  routes: [
    { path: '/till', meta: { full: true }, component: () => import('./TillPage.vue') },
    { path: '/till/customer', meta: { full: true }, component: () => import('./CustomerScreen.vue') },
    { path: '/pos/settlement', component: () => import('./SettlementPage.vue') },
    { path: '/pos/stock-pending', component: () => import('./StockPendingPage.vue') },
    { path: '/kitchen', meta: { full: true }, component: () => import('./KitchenPage.vue') },
    { path: '/pos/floor', component: () => import('./FloorPage.vue') },
    { path: '/pos/menu-cards', component: () => import('./MenuCardsPage.vue') },
    { path: '/open/menu/:key', meta: { open: 'page' }, component: () => import('./OpenMenuPage.vue') },
    { path: '/pos/settings', component: () => import('./SettingsPage.vue') },
  ],
} satisfies WebModule
