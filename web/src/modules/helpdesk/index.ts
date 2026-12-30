import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'helpdesk',
  title: 'Help desk',
  icon: 'i-lucide-headset',
  order: 450,
  group: 'Services',
  firstSteps: [
    { type: 'helpdesk.ticket', title: 'Answer a first ticket', text: 'Mail can become a ticket by itself.' },
  ],
  icons: {
    'helpdesk.ticket': 'i-lucide-ticket', 'helpdesk.repair': 'i-lucide-wrench', 'helpdesk.question': 'i-lucide-message-circle-question-mark', 'helpdesk.visit': 'i-lucide-map-pin-house', 'helpdesk.visit_kind': 'i-lucide-list-checks', 'helpdesk.article': 'i-lucide-book-open', 'helpdesk.saved_reply': 'i-lucide-message-square-quote', 'helpdesk.queue': 'i-lucide-inbox',
    'helpdesk.problem': 'i-lucide-bug', 'helpdesk.quality': 'i-lucide-star', 'helpdesk.blocked_sender': 'i-lucide-ban', 'helpdesk.team': 'i-lucide-users-round', 'helpdesk.service_target': 'i-lucide-timer', 'helpdesk.working_hours': 'i-lucide-clock', 'helpdesk.survey': 'i-lucide-smile', 'helpdesk.support_plan': 'i-lucide-shield', 'helpdesk.support_contract': 'i-lucide-shield-check',
  },
  links: [{ to: '/helpdesk/ask', title: 'Ask our team', icon: 'i-lucide-life-buoy' }, { to: '/visits', title: 'My visits', icon: 'i-lucide-smartphone', permission: 'helpdesk.visit.view' }, { to: '/helpdesk/visits', title: 'Visit plan', icon: 'i-lucide-calendar-range', permission: 'helpdesk.visit.view' }, { to: '/helpdesk/chats', title: 'Live chats', icon: 'i-lucide-messages-square', permission: 'helpdesk.ticket.answer' }, { to: '/helpdesk/settings', title: 'Help desk settings', icon: 'i-lucide-sliders-horizontal', permission: 'helpdesk.settings.manage' }],
  panels: { 'helpdesk.visit': defineAsyncComponent(() => import('./VisitPanel.vue')) },
  routes: [
    { path: '/visits', meta: { full: true }, component: () => import('./MyVisitsPage.vue') },
    { path: '/helpdesk/visits', component: () => import('./VisitsPage.vue') },
    { path: '/r/helpdesk.ticket/:id', component: () => import('./TicketRoute.vue') },
    { path: '/helpdesk/ask', component: () => import('./StaffPage.vue') },
    { path: '/helpdesk/chats', component: () => import('./ChatsPage.vue') },
    { path: '/helpdesk/settings', component: () => import('./SettingsPage.vue') },
    { path: '/help/t/:token', meta: { open: 'page' }, component: () => import('./RequestPage.vue') },
    { path: '/help/chat/:company', meta: { open: 'page' }, component: () => import('./ChatWindow.vue') },
    { path: '/help/:company', meta: { open: 'page' }, component: () => import('./HelpPage.vue') },
    { path: '/help/:company/questions', meta: { open: 'page' }, component: () => import('./QuestionsPage.vue') },
    { path: '/help/:company/questions/:id', meta: { open: 'page' }, component: () => import('./QuestionPage.vue') },
    { path: '/help/:company/:id', meta: { open: 'page' }, component: () => import('./ArticlePage.vue') },
  ],
} satisfies WebModule
