import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'subscriptions',
  title: 'Subscriptions',
  icon: 'i-lucide-refresh-cw',
  order: 460,
  group: 'Sell',
  firstSteps: [
    { type: 'subscriptions.plan', title: 'Make a plan', text: 'What people get, and how often they pay.' },
    { type: 'subscriptions.subscription', title: 'Start a subscription', text: 'Invoices then make themselves.' },
  ],
  icons: { 'subscriptions.partner': 'i-lucide-handshake', 'subscriptions.card': 'i-lucide-id-card', 'subscriptions.door': 'i-lucide-door-open', 'subscriptions.subscription': 'i-lucide-refresh-cw', 'subscriptions.plan': 'i-lucide-layers', 'subscriptions.credit': 'i-lucide-coins', 'subscriptions.term': 'i-lucide-file-signature', 'subscriptions.price': 'i-lucide-tag', 'subscriptions.coupon': 'i-lucide-ticket-percent' },
  panels: {
    'subscriptions.card': defineAsyncComponent(() => import('./CardPanel.vue')),
    'subscriptions.subscription': defineAsyncComponent(() => import('./SubscriptionPanel.vue')), 'subscriptions.plan': defineAsyncComponent(() => import('./PlanPanel.vue')), 'subscriptions.price': defineAsyncComponent(() => import('./PricePanel.vue')),
  },
  links: [
    { to: '/subscriptions/billing', title: 'Billing exceptions', icon: 'i-lucide-receipt-text', permission: 'subscriptions.subscription.view' },
    { to: '/subscriptions/door', title: 'Check cards', icon: 'i-lucide-scan-qr-code', permission: 'subscriptions.door_check.view' },
    { to: '/subscriptions/settings', title: 'Subscription settings', icon: 'i-lucide-sliders-horizontal', permission: 'subscriptions.settings.manage' },
  ],
  routes: [
    { path: '/subscriptions/door', component: () => import('./DoorPage.vue') },
    { path: '/subscriptions/billing', component: () => import('./BillingExceptionsPage.vue') },
    { path: '/subscriptions/settings', component: () => import('./SettingsPage.vue') },
    { path: '/open/subscribe/confirm/:token', meta: { open: 'page' }, component: () => import('./SubscribeConfirm.vue') },
    { path: '/open/subscribe/:company', meta: { open: 'page' }, component: () => import('./SubscribePage.vue') },
    { path: '/open/subscriptions/:token', meta: { open: 'page' }, component: () => import('./OpenSubscriptionPage.vue') },
  ],
} satisfies WebModule
