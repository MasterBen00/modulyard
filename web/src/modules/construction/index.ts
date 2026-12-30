import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

const outside = defineAsyncComponent(() => import('./OutsidePanel.vue'))

export default {
  key: 'construction',
  title: 'Construction',
  icon: 'i-lucide-hard-hat',
  order: 352,
  group: 'Services',
  firstSteps: [
    { type: 'construction.rate', title: 'Fill your price book', text: 'What an hour, a bag and a square metre cost you. Usual rates can be added at once.', to: '/construction/settings' },
    { type: 'construction.estimate', title: 'Work out your first price', text: 'Quantities and rates become a price the client can say yes to.' },
    { type: 'construction.sheet', title: 'Write the first day sheet', text: 'Who worked, on what, and how much got done.' },
  ],
  icons: {
    'construction.estimate': 'i-lucide-calculator', 'construction.rate': 'i-lucide-book-open-text', 'construction.resource': 'i-lucide-coins', 'construction.sheet': 'i-lucide-notebook-pen', 'construction.machine': 'i-lucide-tractor', 'construction.drawing': 'i-lucide-ruler',
    'construction.question': 'i-lucide-circle-question-mark', 'construction.variation': 'i-lucide-file-diff', 'construction.defect': 'i-lucide-triangle-alert', 'construction.inspection': 'i-lucide-clipboard-check', 'construction.checklist': 'i-lucide-list-checks', 'construction.incident': 'i-lucide-shield-alert',
  },
  pictures: ['construction.defect'],
  panels: {
    'construction.estimate': defineAsyncComponent(() => import('./EstimatePanel.vue')),
    'construction.question': outside, 'construction.variation': outside, 'construction.defect': outside,
    'construction.inspection': defineAsyncComponent(() => import('./InspectionPanel.vue')),
    'construction.drawing': defineAsyncComponent(() => import('./DrawingPanel.vue')),
    'projects.project': defineAsyncComponent(() => import('./ProjectSitePanel.vue')),
  },
  links: [
    { to: '/construction/sites', title: 'Building sites', icon: 'i-lucide-construction', permission: 'construction.defect.view', first: true },
    { to: '/construction/settings', title: 'Construction settings', icon: 'i-lucide-sliders-horizontal', permission: 'construction.settings.manage' },
  ],
  routes: [
    { path: '/construction/sites', component: () => import('./SitesPage.vue') },
    { path: '/construction/site/:id', component: () => import('./SitePage.vue') },
    { path: '/construction/cost/:id', component: () => import('./CostPage.vue') },
    { path: '/construction/drawing/:id', component: () => import('./DrawingPage.vue') },
    { path: '/construction/inspection/:id', component: () => import('./InspectionPage.vue') },
    { path: '/construction/settings', component: () => import('./SettingsPage.vue') },
    { path: '/building/:company/:key', meta: { open: 'page' }, component: () => import('./OpenBuildPage.vue') },
  ],
} satisfies WebModule
