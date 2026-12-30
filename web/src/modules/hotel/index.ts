import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'hotel',
  title: 'Hotel',
  icon: 'i-lucide-bed-double',
  order: 333,
  group: 'Services',
  firstSteps: [
    { type: 'hotel.room_type', title: 'Add a kind of room', text: 'How many sleep there, and its price.' },
    { type: 'hotel.room', title: 'Add your rooms', text: 'Each room belongs to a kind.' },
    { type: 'hotel.reservation', title: 'Take a reservation', text: 'The front desk then sees who arrives.' },
  ],
  icons: {
    'hotel.reservation': 'i-lucide-calendar-check', 'hotel.stay_group': 'i-lucide-users', 'hotel.guest_card': 'i-lucide-id-card', 'hotel.request': 'i-lucide-concierge-bell', 'hotel.found': 'i-lucide-umbrella', 'hotel.block': 'i-lucide-construction',
    'hotel.room_type': 'i-lucide-bed-double', 'hotel.room': 'i-lucide-door-closed', 'hotel.plan': 'i-lucide-tags', 'hotel.season': 'i-lucide-calendar-range', 'hotel.extra': 'i-lucide-coffee', 'hotel.calendar': 'i-lucide-calendar-sync',
  },
  panels: {
    'hotel.reservation': defineAsyncComponent(() => import('./StayPanel.vue')),
    'hotel.stay_group': defineAsyncComponent(() => import('./GroupPanel.vue')),
    'hotel.calendar': defineAsyncComponent(() => import('./CalendarPanel.vue')),
  },
  links: [
    { to: '/hotel/day', title: 'Front desk', icon: 'i-lucide-concierge-bell', permission: 'hotel.reservation.view', first: true },
    { to: '/hotel/board', title: 'Room board', icon: 'i-lucide-gantt-chart', permission: 'hotel.reservation.view', first: true },
    { to: '/hotel/cleaning', title: 'Cleaning', icon: 'i-lucide-spray-can', permission: 'hotel.cleaning.work', first: true },
    { to: '/hotel/prices', title: 'Price calendar', icon: 'i-lucide-calendar-days', permission: 'hotel.plan.view' },
    { to: '/hotel/settings', title: 'Hotel settings', icon: 'i-lucide-sliders-horizontal', permission: 'hotel.settings.manage' },
  ],
  routes: [
    { path: '/hotel/day', component: () => import('./DeskPage.vue') },
    { path: '/hotel/board', component: () => import('./BoardPage.vue') },
    { path: '/hotel/cleaning', component: () => import('./CleaningPage.vue') },
    { path: '/hotel/prices', component: () => import('./PricesPage.vue') },
    { path: '/hotel/settings', component: () => import('./SettingsPage.vue') },
    { path: '/rooms/:company', meta: { open: 'page' }, component: () => import('./OpenRoomsPage.vue') },
    { path: '/stay/:company/:key', meta: { open: 'page' }, component: () => import('./OpenStayPage.vue') },
  ],
} satisfies WebModule
