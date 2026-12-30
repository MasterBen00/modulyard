import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'website',
  title: 'Website',
  icon: 'i-lucide-globe',
  order: 225,
  group: 'Sell',
  firstSteps: [
    { type: 'website.product', title: 'Put a product in your shop', text: 'It then shows on your website.' },
    { type: 'website.delivery_way', title: 'Say how orders arrive', text: 'Delivery and collection, with what they cost.' },
  ],
  icons: {
    'website.page': 'i-lucide-file-text', 'website.product': 'i-lucide-shopping-bag', 'website.store_order': 'i-lucide-package', 'website.order_rule': 'i-lucide-shield-alert', 'website.download': 'i-lucide-download', 'website.buyer': 'i-lucide-store', 'website.coupon': 'i-lucide-ticket-percent', 'website.delivery_way': 'i-lucide-truck',
    'website.seller': 'i-lucide-handshake', 'website.seller_order': 'i-lucide-package-open', 'website.dispute': 'i-lucide-message-square-warning', 'website.seller_payout': 'i-lucide-hand-coins', 'website.other_site': 'i-lucide-panels-top-left', 'website.message': 'i-lucide-message-square', 'website.review': 'i-lucide-star', 'website.question': 'i-lucide-circle-help', 'website.redirect': 'i-lucide-corner-up-right',
  },
  panels: {
    'website.other_site': defineAsyncComponent(() => import('./OtherSitePanel.vue')),
    'website.download': defineAsyncComponent(() => import('./DownloadPanel.vue')),
    'website.page': defineAsyncComponent(() => import('./PagePanel.vue')), 'website.product': defineAsyncComponent(() => import('./ProductPanel.vue')), 'website.store_order': defineAsyncComponent(() => import('./OrderPanel.vue')),
  },
  links: [
    { to: '/website/add', title: 'Add products', icon: 'i-lucide-list-plus', permission: 'website.product.create' },
    { to: '/website/marketplace', title: 'Marketplace', icon: 'i-lucide-warehouse', permission: 'website.seller_payout.view' },
    { to: '/website/settings', title: 'Website settings', icon: 'i-lucide-sliders-horizontal', permission: 'website.settings.manage' },
  ],
  routes: [
    { path: '/website/pages/:id', component: () => import('./PageEditor.vue') },
    { path: '/website/add', component: () => import('./AddProducts.vue') },
    { path: '/website/marketplace', component: () => import('./MarketplacePage.vue') },
    { path: '/website/settings', component: () => import('./SettingsPage.vue') },
  ],
} satisfies WebModule
