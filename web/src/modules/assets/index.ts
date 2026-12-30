import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

// The web server keeps /assets/ for the app's own files, so these addresses begin with /asset/.
export default {
  key: 'assets',
  title: 'Assets',
  icon: 'i-lucide-laptop',
  order: 370,
  group: 'Services',
  firstSteps: [
    { type: 'assets.asset', title: 'Add something you own', text: 'A machine, a vehicle or a computer.' },
  ],
  icons: {
    'assets.asset': 'i-lucide-laptop', 'assets.request': 'i-lucide-triangle-alert', 'assets.work_order': 'i-lucide-wrench', 'assets.plan': 'i-lucide-calendar-sync', 'assets.audit': 'i-lucide-clipboard-check', 'assets.assignment': 'i-lucide-arrow-right-left',
    'assets.premises': 'i-lucide-building-2', 'assets.room': 'i-lucide-door-open', 'assets.utility': 'i-lucide-gauge', 'assets.utility_reading': 'i-lucide-pencil-ruler', 'assets.duty': 'i-lucide-calendar-sync', 'assets.building_check': 'i-lucide-clipboard-check',
    'assets.vehicle': 'i-lucide-car', 'assets.permit': 'i-lucide-hard-hat', 'assets.trip': 'i-lucide-route', 'assets.fuel': 'i-lucide-fuel', 'assets.incident': 'i-lucide-octagon-alert',
    'assets.disposal': 'i-lucide-package-x', 'assets.meter': 'i-lucide-gauge', 'assets.condition': 'i-lucide-thermometer', 'assets.checklist': 'i-lucide-list-checks', 'assets.place': 'i-lucide-map-pin', 'assets.book': 'i-lucide-book-copy', 'assets.category': 'i-lucide-tags',
  },
  panels: {
    'assets.condition': defineAsyncComponent(() => import('./ConditionPanel.vue')),
    'assets.asset': defineAsyncComponent(() => import('./AssetPanels.vue')), 'assets.work_order': defineAsyncComponent(() => import('./WorkPanel.vue')), 'assets.audit': defineAsyncComponent(() => import('./AuditPanel.vue')),
  },
  links: [
    { to: '/asset/scan', title: 'Find by label', icon: 'i-lucide-scan-line', permission: 'assets.asset.view', first: true },
    { to: '/work', title: 'My work orders', icon: 'i-lucide-smartphone', permission: 'assets.work_order.edit', first: true },
    { to: '/asset/report', title: 'Report a breakdown', icon: 'i-lucide-megaphone', permission: 'assets.request.create', first: true },
    { to: '/asset/labels', title: 'Print asset labels', icon: 'i-lucide-qr-code', permission: 'assets.asset.view' },
    { to: '/asset/depreciation', title: 'Post depreciation', icon: 'i-lucide-trending-down', permission: 'assets.money.post' },
    { to: '/asset/settings', title: 'Asset settings', icon: 'i-lucide-sliders-horizontal', permission: 'assets.settings.manage' },
  ],
  routes: [
    { path: '/work', meta: { full: true }, component: () => import('./MyWorkPage.vue') },
    { path: '/asset/scan', component: () => import('./ScanPage.vue') },
    { path: '/asset/find/:number', component: () => import('./ScanPage.vue') },
    { path: '/asset/report', component: () => import('./ReportPage.vue') },
    { path: '/asset/labels', component: () => import('./LabelsPage.vue') },
    { path: '/asset/audit/:id', component: () => import('./AuditPage.vue') },
    { path: '/asset/depreciation', component: () => import('./DepreciationPage.vue') },
    { path: '/asset/settings', component: () => import('./SettingsPage.vue') },
  ],
} satisfies WebModule
