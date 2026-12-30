import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'marketing',
  title: 'Marketing',
  icon: 'i-lucide-megaphone',
  order: 170,
  group: 'Sell',
  firstSteps: [
    { type: 'marketing.audience', title: 'Choose who hears from you', text: 'An audience fills itself by the rules you set.' },
  ],
  icons: {
    'marketing.post': 'i-lucide-calendar-days', 'marketing.journey': 'i-lucide-route',
    'marketing.campaign': 'i-lucide-send', 'marketing.brand_asset': 'i-lucide-palette', 'marketing.audience': 'i-lucide-users-round', 'marketing.template': 'i-lucide-layout-template', 'marketing.consent': 'i-lucide-shield-check',
    'marketing.text_campaign': 'i-lucide-message-square-text', 'marketing.text_consent': 'i-lucide-smartphone',
    'marketing.referral': 'i-lucide-user-round-plus', 'marketing.referral_code': 'i-lucide-ticket', 'marketing.referral_programme': 'i-lucide-gift',
    'marketing.topic': 'i-lucide-tags', 'marketing.form': 'i-lucide-panel-top', 'marketing.entry': 'i-lucide-inbox', 'marketing.tracked_link': 'i-lucide-link', 'marketing.survey': 'i-lucide-message-circle-question', 'marketing.event': 'i-lucide-calendar-heart', 'marketing.guest': 'i-lucide-ticket',
  },
  panels: {
    'marketing.text_campaign': defineAsyncComponent(() => import('./TextCampaignPanel.vue')),
    'marketing.journey': defineAsyncComponent(() => import('./JourneyPanel.vue')),
    'marketing.post': defineAsyncComponent(() => import('./PostPanel.vue')),
    'marketing.referral_code': defineAsyncComponent(() => import('./ReferralPanel.vue')),
    'marketing.survey': defineAsyncComponent(() => import('./SurveyPanel.vue')), 'marketing.event': defineAsyncComponent(() => import('./EventPanel.vue')),
    'marketing.campaign': defineAsyncComponent(() => import('./CampaignPanel.vue')), 'marketing.audience': defineAsyncComponent(() => import('./AudiencePanel.vue')),
    'marketing.template': defineAsyncComponent(() => import('./TemplatePanel.vue')), 'marketing.consent': defineAsyncComponent(() => import('./ConsentPanel.vue')),
    'marketing.form': defineAsyncComponent(() => import('./FormPanel.vue')), 'marketing.entry': defineAsyncComponent(() => import('./EntryPanel.vue')),
    'marketing.tracked_link': defineAsyncComponent(() => import('./LinkPanel.vue')), 'contacts.contact': defineAsyncComponent(() => import('./ContactPanel.vue')),
  },
  links: [{ to: '/marketing/settings', title: 'Marketing settings', icon: 'i-lucide-sliders-horizontal', permission: 'marketing.settings.manage' }],
  routes: [
    { path: '/marketing/settings', component: () => import('./SettingsPage.vue') },
    { path: '/marketing/design/:type(campaign|template|form)/:id', component: () => import('./DesignPage.vue') },
    { path: '/marketing/results/:id', component: () => import('./ResultsPage.vue') },
    { path: '/open/marketing/form/:code', meta: { open: 'page' }, component: () => import('./FormPage.vue') },
    { path: '/open/marketing/survey/:code', meta: { open: 'page' }, component: () => import('./SurveyPage.vue') },
    { path: '/open/marketing/event/:code', meta: { open: 'page' }, component: () => import('./EventPage.vue') },
    { path: '/open/marketing/invite/:code', meta: { open: 'page' }, component: () => import('./InvitePage.vue') },
    { path: '/open/marketing/ticket/:token', meta: { open: 'page' }, component: () => import('./TicketPage.vue') },
    { path: '/open/marketing/leave/:token', meta: { open: 'page' }, component: () => import('./LeavePage.vue') },
    { path: '/open/marketing/text/:token', meta: { open: 'page' }, component: () => import('./TextStopPage.vue') },
    { path: '/open/marketing/confirm/:token', meta: { open: 'page' }, component: () => import('./ConfirmPage.vue') },
  ],
} satisfies WebModule
