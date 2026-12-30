import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'bookings',
  title: 'Bookings',
  icon: 'i-lucide-calendar-check',
  order: 360,
  group: 'Services',
  firstSteps: [
    { type: 'bookings.service', title: 'Add a service people can book', text: 'How long it takes and what it costs.' },
    { type: 'bookings.schedule', title: 'Set the opening hours', text: 'Only free times can be booked.' },
  ],
  icons: {
    'bookings.booking': 'i-lucide-calendar-check', 'bookings.session': 'i-lucide-users', 'bookings.waiting': 'i-lucide-hourglass', 'bookings.service': 'i-lucide-concierge-bell', 'bookings.price_rule': 'i-lucide-badge-percent', 'bookings.resource': 'i-lucide-armchair',
    'bookings.schedule': 'i-lucide-clock', 'bookings.day_off': 'i-lucide-tree-palm', 'bookings.cancel_rule': 'i-lucide-calendar-x', 'bookings.pass': 'i-lucide-ticket', 'bookings.pass_type': 'i-lucide-tickets',
  },
  panels: {
    'bookings.booking': defineAsyncComponent(() => import('./BookingPanel.vue')), 'bookings.session': defineAsyncComponent(() => import('./SessionPanel.vue')), 'bookings.service': defineAsyncComponent(() => import('./ServicePanel.vue')),
    'bookings.schedule': defineAsyncComponent(() => import('./WeekPanel.vue')),
  },
  links: [
    { to: '/bookings/calendar', title: 'Front desk', icon: 'i-lucide-calendar-days', permission: 'bookings.booking.view' },
    { to: '/bookings/stand-ins', title: 'Find a stand-in', icon: 'i-lucide-user-round-check', permission: 'bookings.booking.edit' },
    { to: '/bookings/free-times', title: 'Fill free times', icon: 'i-lucide-calendar-search', permission: 'bookings.booking.edit' },
    { to: '/bookings/waiting-room', title: 'Waiting room screen', icon: 'i-lucide-monitor', permission: 'bookings.booking.view' },
    { to: '/bookings/settings', title: 'Booking settings', icon: 'i-lucide-sliders-horizontal', permission: 'bookings.settings.manage' },
  ],
  routes: [
    { path: '/bookings/calendar', component: () => import('./CalendarPage.vue') },
    { path: '/bookings/stand-ins', component: () => import('./StandInsPage.vue') },
    { path: '/bookings/free-times', component: () => import('./FreeTimesPage.vue') },
    { path: '/bookings/waiting-room', meta: { full: true }, component: () => import('./WaitingRoomPage.vue') },
    { path: '/bookings/settings', component: () => import('./SettingsPage.vue') },
    { path: '/open/bookings/page/:code', meta: { open: 'page' }, component: () => import('./OpenBookingPage.vue') },
    { path: '/open/bookings/my/:token', meta: { open: 'page' }, component: () => import('./OpenMinePage.vue') },
    { path: '/open/bookings/offer/:token', meta: { open: 'page' }, component: () => import('./OpenOfferPage.vue') },
  ],
} satisfies WebModule
