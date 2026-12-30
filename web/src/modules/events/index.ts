import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'events',
  title: 'Events and tickets',
  icon: 'i-lucide-ticket',
  order: 354,
  group: 'Services',
  firstSteps: [
    { type: 'events.hall', title: 'Draw your hall', text: 'Rows with seats, or areas where people stand. Skip it when you have no fixed places.' },
    { type: 'events.event', title: 'Plan your first event', text: 'When it is, and what a ticket costs. Then put it on sale.' },
    { type: 'events.booking', title: 'Sell a ticket', text: 'Buy one on the page of the event, as your guests do, or sell it yourself.', to: '/events/on' },
  ],
  icons: { 'events.event': 'i-lucide-calendar-heart', 'events.hall': 'i-lucide-armchair', 'events.code': 'i-lucide-badge-percent', 'events.booking': 'i-lucide-receipt-text', 'events.ticket': 'i-lucide-ticket', 'events.waiting': 'i-lucide-hourglass' },
  panels: {
    'events.event': defineAsyncComponent(() => import('./EventPanel.vue')),
    'events.booking': defineAsyncComponent(() => import('./BookingPanel.vue')),
    'events.hall': defineAsyncComponent(() => import('./HallPanel.vue')),
  },
  links: [
    { to: '/events/on', title: 'What is on', icon: 'i-lucide-calendar-check', permission: 'events.event.view', first: true },
    { to: '/events/settings', title: 'Event settings', icon: 'i-lucide-sliders-horizontal', permission: 'events.settings.manage' },
  ],
  routes: [
    { path: '/events/on', component: () => import('./OnPage.vue') },
    { path: '/events/desk/:id', component: () => import('./DeskPage.vue') },
    { path: '/events/door/:id', component: () => import('./DoorPage.vue') },
    { path: '/events/settings', component: () => import('./SettingsPage.vue') },
    { path: '/shows/:company', meta: { open: 'page' }, component: () => import('./ProgrammePage.vue') },
    { path: '/show/:company/:id', meta: { open: 'page' }, component: () => import('./ShowPage.vue') },
    { path: '/tickets/:company/:key', meta: { open: 'page' }, component: () => import('./GuestBookingPage.vue') },
    { path: '/pass/:company/:code', meta: { open: 'page' }, component: () => import('./PassPage.vue') },
  ],
} satisfies WebModule
