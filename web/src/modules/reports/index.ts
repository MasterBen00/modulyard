import type { WebModule } from '../../core/modules'

/** Shows the reports of every module. */
export default {
  key: 'reports',
  title: 'Reports',
  icon: 'i-lucide-chart-column',
  order: 900,
  group: 'Money and control',
  links: [
    { to: '/dashboards', title: 'Dashboards', icon: 'i-lucide-layout-dashboard' },
    { to: '/reports', title: 'All reports', icon: 'i-lucide-chart-column' },
    { to: '/figures', title: 'Figures and goals', icon: 'i-lucide-target' },
    { to: '/figure-review', title: 'Month review', icon: 'i-lucide-notebook-pen' },
    { to: '/report-emails', title: 'Reports by email', icon: 'i-lucide-mail-check' },
  ],
  routes: [
    { path: '/dashboards/:key?', component: () => import('./DashboardPage.vue') },
    { path: '/reports', component: () => import('./ReportsPage.vue') },
    { path: '/reports/build/:id?', component: () => import('./BuilderPage.vue') },
    { path: '/reports/own/:id', component: () => import('./OwnReportPage.vue') },
    { path: '/reports/:key', component: () => import('./ReportPage.vue') },
    { path: '/figure-review', component: () => import('./ReviewPage.vue') },
    { path: '/figures', component: () => import('./FiguresPage.vue') },
    // Where an alert about a figure leads.
    { path: '/r/reports.alert/:id', redirect: '/figures' },
    { path: '/r/reports.goal/:id', redirect: '/figures' },
    { path: '/open/chart/:code', meta: { open: 'page' }, component: () => import('./OutsideChart.vue') },
    { path: '/report-emails', component: () => import('./EmailsPage.vue') },
  ],
} satisfies WebModule
