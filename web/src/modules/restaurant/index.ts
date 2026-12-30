import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'restaurant',
  title: 'Restaurant',
  icon: 'i-lucide-utensils',
  order: 332,
  group: 'Services',
  firstSteps: [
    { type: 'restaurant.dish', title: 'Add a dish', text: 'With its recipe, price and allergens.' },
    { type: 'restaurant.reservation', title: 'Write down a reservation', text: 'Guests can also book on your website.' },
  ],
  icons: {
    'restaurant.reservation': 'i-lucide-calendar-check', 'restaurant.waiting': 'i-lucide-hourglass', 'restaurant.guest': 'i-lucide-user-star', 'restaurant.event': 'i-lucide-party-popper', 'restaurant.feedback': 'i-lucide-star', 'restaurant.set_menu': 'i-lucide-book-open', 'restaurant.dish': 'i-lucide-salad', 'restaurant.waste': 'i-lucide-trash-2',
    'restaurant.safety_check': 'i-lucide-thermometer', 'restaurant.tip_share': 'i-lucide-hand-coins', 'restaurant.service': 'i-lucide-clock', 'restaurant.closed_day': 'i-lucide-calendar-off', 'restaurant.table_rule': 'i-lucide-armchair', 'restaurant.table_group': 'i-lucide-combine', 'restaurant.prep_item': 'i-lucide-chef-hat', 'restaurant.safety_point': 'i-lucide-clipboard-check',
  },
  panels: {
    'restaurant.reservation': defineAsyncComponent(() => import('./ReservationPanel.vue')),
    'restaurant.event': defineAsyncComponent(() => import('./EventPanel.vue')),
  },
  links: [
    { to: '/restaurant/day', title: 'Tables today', icon: 'i-lucide-utensils', permission: 'restaurant.reservation.view', first: true },
    { to: '/restaurant/kitchen', title: 'Kitchen list', icon: 'i-lucide-chef-hat', permission: 'restaurant.kitchen.work', first: true },
    { to: '/restaurant/settings', title: 'Restaurant settings', icon: 'i-lucide-sliders-horizontal', permission: 'restaurant.settings.manage' },
  ],
  routes: [
    { path: '/restaurant/day', component: () => import('./DayPage.vue') },
    { path: '/restaurant/kitchen', component: () => import('./KitchenPage.vue') },
    { path: '/restaurant/settings', component: () => import('./SettingsPage.vue') },
    { path: '/table/:company', meta: { open: 'page' }, component: () => import('./OpenTablePage.vue') },
    { path: '/table/:company/menu', meta: { open: 'page' }, component: () => import('./OpenMenuPage.vue') },
    { path: '/table/:company/feedback/:key', meta: { open: 'page' }, component: () => import('./OpenFeedbackPage.vue') },
  ],
} satisfies WebModule
