import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'crm',
  title: 'CRM',
  icon: 'i-lucide-funnel',
  order: 150,
  group: 'Sell',
  firstSteps: [
    { type: 'crm.lead', title: 'Write down a lead', text: 'Somebody who asked, before they buy.' },
    { type: 'crm.deal', title: 'Open a deal', text: 'Follow what it is worth and what comes next.' },
  ],
  icons: {
    'crm.lead': 'i-lucide-user-round-plus', 'crm.deal': 'i-lucide-handshake', 'crm.activity': 'i-lucide-phone', 'crm.email_template': 'i-lucide-mail', 'crm.web_form': 'i-lucide-panel-top', 'crm.meeting_page': 'i-lucide-calendar-clock',
    'crm.account_plan': 'i-lucide-map-pinned', 'crm.care': 'i-lucide-heart-pulse', 'crm.partner': 'i-lucide-user-round-check', 'crm.sequence': 'i-lucide-mails', 'crm.target': 'i-lucide-goal', 'crm.pipeline': 'i-lucide-square-kanban', 'crm.stage': 'i-lucide-milestone', 'crm.assign_rule': 'i-lucide-split', 'crm.area': 'i-lucide-map', 'crm.score_rule': 'i-lucide-gauge', 'crm.source': 'i-lucide-megaphone', 'crm.interest': 'i-lucide-heart', 'crm.reason': 'i-lucide-circle-help',
  },
  panels: {
    'crm.activity': defineAsyncComponent(() => import('./OwnMailPanel.vue')),
    'crm.lead': defineAsyncComponent(() => import('./LeadPanel.vue')), 'crm.deal': defineAsyncComponent(() => import('./DealPanel.vue')),
    'crm.care': defineAsyncComponent(() => import('./CarePanel.vue')),
    'crm.pipeline': defineAsyncComponent(() => import('./PipelinePanel.vue')), 'crm.web_form': defineAsyncComponent(() => import('./WebFormPanel.vue')), 'crm.meeting_page': defineAsyncComponent(() => import('./MeetingPagePanel.vue')),
  },
  links: [{ to: '/crm/card', title: 'Scan a business card', icon: 'i-lucide-scan-text', permission: 'crm.lead.create' }, { to: '/crm/calendar', title: 'Calendar address', icon: 'i-lucide-calendar-sync', permission: 'crm.activity.view' }, { to: '/crm/mailbox', title: 'My mailbox', icon: 'i-lucide-mailbox', permission: 'crm.email.send' }],
  routes: [
    { path: '/r/crm.deal', component: () => import('./DealsPage.vue') },
    { path: '/crm/card', component: () => import('./CardPage.vue') },
    { path: '/crm/mailbox', component: () => import('./MailboxPage.vue') },
    { path: '/crm/calendar', component: () => import('./CalendarPage.vue') },
    { path: '/open/crm/form/:code', meta: { open: 'page' }, component: () => import('./WebFormPage.vue') },
    { path: '/open/crm/deal-plan/:token', meta: { open: 'page' }, component: () => import('./OpenDealPlan.vue') },
    { path: '/open/meet/:code', meta: { open: 'page' }, component: () => import('./MeetPage.vue') },
    { path: '/open/meeting/:token', meta: { open: 'page' }, component: () => import('./MeetingPage.vue') },
    { path: '/open/crm/stop/:code', meta: { open: 'page' }, component: () => import('./StopPage.vue') },
  ],
} satisfies WebModule
