import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'catalogue',
  pictures: ['catalogue.item'],
  title: 'Items and prices',
  icon: 'i-lucide-package',
  order: 200,
  group: 'Sell',
  firstSteps: [
    { type: 'catalogue.item', title: 'Add something you sell', text: 'A product or a service, with its price.' },
  ],
  icons: {
    'catalogue.item': 'i-lucide-package', 'catalogue.category': 'i-lucide-folder-tree', 'catalogue.brand': 'i-lucide-badge',
    'catalogue.unit': 'i-lucide-ruler', 'catalogue.tax_group': 'i-lucide-percent', 'catalogue.price_list': 'i-lucide-tags',
  },
  panels: { 'catalogue.item': defineAsyncComponent(() => import('./ItemPanel.vue')), 'catalogue.price_list': defineAsyncComponent(() => import('./PriceListPanel.vue')) },
  links: [{ to: '/catalogue/price-update', title: 'Change prices', icon: 'i-lucide-trending-up', permission: 'catalogue.item.edit' }],
  routes: [{ path: '/catalogue/price-update', component: () => import('./PriceUpdatePage.vue') }],
} satisfies WebModule
