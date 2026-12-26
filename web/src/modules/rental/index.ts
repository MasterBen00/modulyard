import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'rental',
  title: 'Rental',
  icon: 'i-lucide-key-round',
  order: 365,
  group: 'Services',
  icons: {
    'rental.contract': 'i-lucide-file-signature', 'rental.cover': 'i-lucide-shield-check', 'rental.item': 'i-lucide-camera', 'rental.route': 'i-lucide-route', 'rental.unit': 'i-lucide-qr-code', 'rental.block': 'i-lucide-construction', 'rental.upkeep': 'i-lucide-wrench', 'rental.rate': 'i-lucide-tags', 'rental.season': 'i-lucide-sun',
    'rental.document_kind': 'i-lucide-id-card', 'rental.customer_document': 'i-lucide-file-check', 'rental.handover': 'i-lucide-hand-helping', 'rental.damage': 'i-lucide-hammer', 'rental.hired_in': 'i-lucide-arrow-down-to-line', 'rental.operator_job': 'i-lucide-hard-hat',
  },
  panels: {
    'rental.contract': defineAsyncComponent(() => import('./RentalPanel.vue')), 'rental.item': defineAsyncComponent(() => import('./ItemPanel.vue')), 'rental.damage': defineAsyncComponent(() => import('./DamagePanel.vue')),
  },
  links: [
    { to: '/rental/calendar', title: 'Rental calendar', icon: 'i-lucide-calendar-range', permission: 'rental.contract.view', first: true },
    { to: '/rental/settings', title: 'Rental settings', icon: 'i-lucide-sliders-horizontal', permission: 'rental.settings.manage' },
  ],
  routes: [
    { path: '/rental/calendar', component: () => import('./CalendarPage.vue') },
    { path: '/rental/settings', component: () => import('./SettingsPage.vue') },
    { path: '/rent/:company', meta: { open: 'page' }, component: () => import('./OpenRentPage.vue') },
  ],
} satisfies WebModule
