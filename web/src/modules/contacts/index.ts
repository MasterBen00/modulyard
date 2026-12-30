import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'contacts',
  title: 'Contacts',
  icon: 'i-lucide-contact',
  order: 100,
  group: 'Work together',
  firstSteps: [
    { type: 'contacts.contact', title: 'Add your first contact', text: 'Customers, suppliers and people all start here.' },
  ],
  icons: { 'contacts.contact': 'i-lucide-contact', 'contacts.bank_account': 'i-lucide-landmark', 'contacts.relation': 'i-lucide-network', 'contacts.portal_person': 'i-lucide-door-open' },
  panels: { 'contacts.contact': defineAsyncComponent(() => import('./ContactPanel.vue')) },
  links: [{ to: '/contacts/map', title: 'Map', icon: 'i-lucide-map', permission: 'contacts.contact.view' }],
  routes: [{ path: '/contacts/map', component: () => import('./MapPage.vue') }, { path: '/open/portal/:company', meta: { open: 'page' }, component: () => import('./PortalPage.vue') }],
} satisfies WebModule
