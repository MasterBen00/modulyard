import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

const RequestPanel = defineAsyncComponent(() => import('./RequestPanel.vue'))
const InterviewPanel = defineAsyncComponent(() => import('./InterviewPanel.vue'))
const request = () => import('./RequestPage.vue')

export default {
  key: 'hr',
  title: 'HR',
  icon: 'i-lucide-id-card',
  order: 480,
  group: 'People',
  firstSteps: [
    { type: 'hr.employee', title: 'Add an employee', text: 'Leave, hours and papers belong to them.' },
  ],
  icons: {
    'hr.employee': 'i-lucide-users', 'hr.contract': 'i-lucide-file-signature', 'hr.pay_plan': 'i-lucide-hand-coins', 'hr.pay_band': 'i-lucide-chart-no-axes-gantt', 'hr.job': 'i-lucide-route', 'hr.document': 'i-lucide-file-badge', 'hr.skill': 'i-lucide-sparkles', 'hr.skill_held': 'i-lucide-badge-check', 'hr.step': 'i-lucide-list-checks',
    'hr.attendance': 'i-lucide-clock', 'hr.correction': 'i-lucide-clock-alert', 'hr.roster': 'i-lucide-calendar-range', 'hr.leave_request': 'i-lucide-tree-palm', 'hr.leave_entry': 'i-lucide-notebook-tabs', 'hr.claim': 'i-lucide-receipt',
    'hr.survey': 'i-lucide-message-circle-question', 'hr.staff_case': 'i-lucide-scale', 'hr.goal': 'i-lucide-target', 'hr.benefit': 'i-lucide-heart-handshake', 'hr.benefit_holder': 'i-lucide-shield-check', 'hr.review': 'i-lucide-clipboard-pen', 'hr.review_round': 'i-lucide-refresh-cw', 'hr.feedback': 'i-lucide-message-square-quote', 'hr.position': 'i-lucide-briefcase', 'hr.shift': 'i-lucide-sun', 'hr.week': 'i-lucide-calendar-days', 'hr.week_rule': 'i-lucide-calendar-check', 'hr.holiday': 'i-lucide-party-popper', 'hr.leave_type': 'i-lucide-tags', 'hr.leave_rule': 'i-lucide-scale',
    'hr.opening': 'i-lucide-megaphone', 'hr.applicant': 'i-lucide-user-round-search', 'hr.interview': 'i-lucide-messages-square', 'hr.offer': 'i-lucide-handshake',
    'hr.claim_kind': 'i-lucide-wallet-cards', 'hr.checklist': 'i-lucide-clipboard-list', 'hr.branch_time': 'i-lucide-globe',
  },
  panels: {
    'hr.headcount_plan': defineAsyncComponent(() => import('./HeadcountPanel.vue')),
    'hr.employee': defineAsyncComponent(() => import('./EmployeePanel.vue')), 'hr.contract': defineAsyncComponent(() => import('./ContractPanel.vue')),
    'hr.pay_plan': defineAsyncComponent(() => import('./PayPlanPanel.vue')),
    'hr.leave_request': RequestPanel, 'hr.correction': RequestPanel, 'hr.claim': RequestPanel,
    'hr.opening': defineAsyncComponent(() => import('./OpeningPanel.vue')), 'hr.applicant': defineAsyncComponent(() => import('./ApplicantPanel.vue')), 'hr.interview': InterviewPanel,
  },
  links: [
    { to: '/hr/me', title: 'My HR', icon: 'i-lucide-circle-user-round', permission: 'hr.self.create', first: true },
    { to: '/hr/growth', title: 'Goals and reviews', icon: 'i-lucide-target', permission: 'hr.self.create', first: true },
    { to: '/hr/swaps', title: 'Shift swaps', icon: 'i-lucide-arrow-left-right', permission: 'hr.self.create', first: true },
    { to: '/hr/team', title: 'My team', icon: 'i-lucide-user-round-check', permission: 'hr.self.create', first: true },
    { to: '/hr/calendar', title: 'Team calendar', icon: 'i-lucide-calendar-heart', permission: 'hr.self.create', first: true },
    { to: '/hr/chart', title: 'Organisation chart', icon: 'i-lucide-network', permission: 'hr.self.create', first: true },
    { to: '/hr/roster', title: 'Roster', icon: 'i-lucide-grid-3x3', permission: 'hr.self.create', first: true },
    { to: '/hr/settings', title: 'HR settings', icon: 'i-lucide-sliders-horizontal', permission: 'hr.settings.manage' },
  ],
  routes: [
    { path: '/hr/me', component: () => import('./MePage.vue') },
    { path: '/hr/claim/:id', component: () => import('./ClaimPage.vue') },
    { path: '/hr/growth', component: () => import('./GrowthPage.vue') },
    { path: '/hr/swaps', component: () => import('./SwapsPage.vue') },
    { path: '/r/hr.swap/:id', redirect: '/hr/swaps' },
    { path: '/r/hr.survey/:id', meta: { hr: 'hr.survey' }, component: request },
    { path: '/hr/team', component: () => import('./TeamPage.vue') },
    { path: '/hr/time/:id', component: () => import('./TimePage.vue') },
    { path: '/hr/calendar', component: () => import('./CalendarPage.vue') },
    { path: '/hr/chart', component: () => import('./ChartPage.vue') },
    { path: '/hr/pay-plan/:id', component: () => import('./PayPlanPage.vue') },
    { path: '/hr/roster', component: () => import('./RosterPage.vue') },
    { path: '/hr/settings', component: () => import('./SettingsPage.vue') },
    { path: '/jobs/:company/:id?', meta: { open: 'page' }, component: () => import('./JobsPage.vue') },
    // Messages lead here, also for people who may not open the lists of HR.
    { path: '/r/hr.leave_request/:id', meta: { hr: 'hr.leave_request' }, component: request },
    { path: '/r/hr.correction/:id', meta: { hr: 'hr.correction' }, component: request },
    { path: '/r/hr.claim/:id', meta: { hr: 'hr.claim' }, component: request },
    { path: '/r/hr.interview/:id', meta: { hr: 'hr.interview' }, component: request },
    ...['hr.goal', 'hr.review', 'hr.feedback'].map((type) => ({ path: `/r/${type}/:id`, meta: { hr: type, to: '/hr/growth' }, component: request })),
    { path: '/r/hr.step/:id', meta: { hr: 'hr.step' }, component: request },
    { path: '/r/hr.document/:id', meta: { hr: 'hr.document' }, component: request },
  ],
} satisfies WebModule
