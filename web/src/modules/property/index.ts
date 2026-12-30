import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

const pictures = defineAsyncComponent(() => import('./PicturesPanel.vue'))

export default {
  key: 'property',
  title: 'Property',
  icon: 'i-lucide-building-2',
  order: 367,
  group: 'Services',
  firstSteps: [
    { type: 'property.property', title: 'Add a property', text: 'A building, or a piece of land.' },
    { type: 'property.unit', title: 'Add a flat or an office', text: 'Each one can have a lease.' },
    { type: 'property.lease', title: 'Write a lease', text: 'Rent bills then make themselves.' },
  ],
  icons: {
    'property.property': 'i-lucide-building-2', 'property.building': 'i-lucide-building', 'property.unit': 'i-lucide-door-open', 'property.resident': 'i-lucide-users', 'property.sale': 'i-lucide-key-round', 'property.enquiry': 'i-lucide-message-circle-question', 'property.lease': 'i-lucide-file-signature',
    'property.rule': 'i-lucide-chart-pie', 'property.tariff': 'i-lucide-tags', 'property.meter': 'i-lucide-gauge', 'property.reading': 'i-lucide-activity', 'property.shop_sales': 'i-lucide-store', 'property.agent_fee': 'i-lucide-badge-percent', 'property.committee': 'i-lucide-users-round', 'property.cost': 'i-lucide-split', 'property.checklist': 'i-lucide-list-checks',
    'property.inspection': 'i-lucide-clipboard-check', 'property.repair': 'i-lucide-wrench', 'property.notice': 'i-lucide-megaphone', 'property.meeting': 'i-lucide-gavel', 'property.visitor': 'i-lucide-user-check',
    'property.big_work': 'i-lucide-hammer', 'property.parcel': 'i-lucide-package', 'property.vehicle_pass': 'i-lucide-car', 'property.found_thing': 'i-lucide-umbrella', 'property.hall': 'i-lucide-warehouse', 'property.hall_booking': 'i-lucide-calendar-check', 'property.duty': 'i-lucide-repeat',
  },
  panels: {
    'property.building': defineAsyncComponent(() => import('./BuildingClosePanel.vue')),
    'property.meeting': defineAsyncComponent(() => import('./MeetingPanel.vue')),
    'property.lease': defineAsyncComponent(() => import('./LeasePanel.vue')), 'property.sale': defineAsyncComponent(() => import('./SalePanel.vue')), 'property.unit': defineAsyncComponent(() => import('./UnitPanel.vue')), 'property.property': defineAsyncComponent(() => import('./PlacePanel.vue')),
    'property.cost': defineAsyncComponent(() => import('./CostPanel.vue')), 'property.enquiry': defineAsyncComponent(() => import('./EnquiryPanel.vue')), 'property.repair': pictures, 'property.inspection': pictures, 'property.reading': pictures,
  },
  links: [
    { to: '/property/vacant', title: 'Empty units', icon: 'i-lucide-door-open', permission: 'property.unit.view', first: true },
    { to: '/property/gate', title: 'Gate', icon: 'i-lucide-shield-check', permission: 'property.visitor.view', first: true },
    { to: '/property/bills', title: 'Rent and bills', icon: 'i-lucide-receipt-text', permission: 'property.invoices.create', first: true },
    { to: '/property/settings', title: 'Property settings', icon: 'i-lucide-sliders-horizontal', permission: 'property.settings.manage' },
  ],
  routes: [
    { path: '/property/vacant', component: () => import('./VacantPage.vue') },
    { path: '/property/gate', component: () => import('./GatePage.vue') },
    { path: '/property/bills', component: () => import('./BillsPage.vue') },
    { path: '/open/building/:token', meta: { open: 'page' }, component: () => import('./OpenBuildingPage.vue') },
    { path: '/property/settings', component: () => import('./SettingsPage.vue') },
  ],
} satisfies WebModule
