import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'charity',
  title: 'Charity',
  icon: 'i-lucide-heart-handshake',
  order: 355,
  group: 'Services',
  firstSteps: [
    { type: 'charity.appeal', title: 'Start an appeal', text: 'What you collect for, and how much it takes. Then open it, and it has a page for giving.' },
    { type: 'charity.fund', title: 'Add a fund', text: 'For money that may be used only for one purpose. Everything else goes to general purposes.' },
    { type: 'charity.shift', title: 'Plan a time to help', text: 'When, where, and how many people you need. Volunteers choose it on their page.' },
  ],
  icons: { 'charity.fund': 'i-lucide-piggy-bank', 'charity.appeal': 'i-lucide-megaphone', 'charity.fundraiser': 'i-lucide-person-standing', 'charity.giver': 'i-lucide-heart', 'charity.gift': 'i-lucide-gift', 'charity.promise': 'i-lucide-repeat', 'charity.grant_won': 'i-lucide-landmark', 'charity.box': 'i-lucide-package', 'charity.claim': 'i-lucide-receipt', 'charity.help': 'i-lucide-life-buoy', 'charity.given': 'i-lucide-hand-heart', 'charity.volunteer': 'i-lucide-users', 'charity.shift': 'i-lucide-calendar-clock', 'charity.signup': 'i-lucide-calendar-check' },
  panels: {
    'charity.fund': defineAsyncComponent(() => import('./FundPanel.vue')),
    'charity.appeal': defineAsyncComponent(() => import('./AppealPanel.vue')),
    'charity.fundraiser': defineAsyncComponent(() => import('./FundraiserPanel.vue')),
    'charity.giver': defineAsyncComponent(() => import('./GiverPanel.vue')),
    'charity.gift': defineAsyncComponent(() => import('./GiftPanel.vue')),
    'charity.promise': defineAsyncComponent(() => import('./PromisePanel.vue')),
    'charity.box': defineAsyncComponent(() => import('./BoxPanel.vue')),
    'charity.grant_won': defineAsyncComponent(() => import('./GrantPanel.vue')),
    'charity.claim': defineAsyncComponent(() => import('./ClaimPanel.vue')),
    'charity.help': defineAsyncComponent(() => import('./HelpPanel.vue')),
    'charity.volunteer': defineAsyncComponent(() => import('./VolunteerPanel.vue')),
    'charity.shift': defineAsyncComponent(() => import('./ShiftPanel.vue')),
  },
  links: [
    { to: '/charity/today', title: 'Charity today', icon: 'i-lucide-heart-handshake', permission: 'charity.appeal.view', first: true },
    { to: '/charity/take', title: 'Write down gifts', icon: 'i-lucide-hand-coins', permission: 'charity.gifts.take', first: true },
    { to: '/charity/year', title: 'Statements and tax', icon: 'i-lucide-file-check', permission: 'charity.money.change' },
    { to: '/charity/settings', title: 'Charity settings', icon: 'i-lucide-sliders-horizontal', permission: 'charity.settings.manage' },
  ],
  routes: [
    { path: '/charity/today', component: () => import('./TodayPage.vue') },
    { path: '/charity/take', component: () => import('./TakePage.vue') },
    { path: '/charity/year', component: () => import('./YearPage.vue') },
    { path: '/charity/settings', component: () => import('./SettingsPage.vue') },
    { path: '/give/:company', meta: { open: 'page' }, component: () => import('./GivePage.vue') },
    { path: '/give/:company/:appeal', meta: { open: 'page' }, component: () => import('./AppealPage.vue') },
    { path: '/gift/:company/:key', meta: { open: 'page' }, component: () => import('./GiftPage.vue') },
    { path: '/giving/:company/:key', meta: { open: 'page' }, component: () => import('./GiverPage.vue') },
    { path: '/helping/:company', meta: { open: 'page' }, component: () => import('./HelpingPage.vue') },
    { path: '/helping/:company/:key', meta: { open: 'page' }, component: () => import('./VolunteerPage.vue') },
    { path: '/ask-for-help/:company', meta: { open: 'page' }, component: () => import('./AskPage.vue') },
  ],
} satisfies WebModule
