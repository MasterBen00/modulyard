import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'projects',
  title: 'Projects',
  icon: 'i-lucide-folder-kanban',
  order: 350,
  group: 'Services',
  firstSteps: [
    { type: 'projects.project', title: 'Start a project', text: 'With a customer and a budget.' },
    { type: 'projects.task', title: 'Give somebody a task', text: 'It shows on their home page.' },
  ],
  icons: {
    'projects.project': 'i-lucide-folder-kanban', 'projects.task': 'i-lucide-square-check-big', 'projects.time': 'i-lucide-clock', 'projects.template': 'i-lucide-copy-plus',
    'projects.change_order': 'i-lucide-file-diff',
    'projects.rate': 'i-lucide-badge-percent', 'projects.hour_pack': 'i-lucide-hourglass', 'projects.log': 'i-lucide-triangle-alert', 'projects.work_item': 'i-lucide-brick-wall', 'projects.measurement': 'i-lucide-ruler', 'projects.site_day': 'i-lucide-notebook-pen', 'projects.subcontract': 'i-lucide-hard-hat', 'projects.role': 'i-lucide-id-card', 'projects.sprint': 'i-lucide-iteration-cw', 'projects.workflow': 'i-lucide-workflow', 'projects.request_form': 'i-lucide-clipboard-pen', 'projects.booking': 'i-lucide-calendar-range',
  },
  panels: {
    'projects.subcontract': defineAsyncComponent(() => import('./SubcontractPanel.vue')),
    'projects.request_form': defineAsyncComponent(() => import('./RequestFormPanel.vue')),
    'projects.project': defineAsyncComponent(() => import('./ProjectPanel.vue')), 'projects.task': defineAsyncComponent(() => import('./TaskPanel.vue')), 'projects.time': defineAsyncComponent(() => import('./TimePanel.vue')),
  },
  links: [
    { to: '/projects/week', title: 'My week', icon: 'i-lucide-calendar-clock', permission: 'projects.time.create' },
    { to: '/my-time', title: 'Hours on the phone', icon: 'i-lucide-smartphone', permission: 'projects.time.create' },
    { to: '/projects/ask', title: 'Ask for something', icon: 'i-lucide-clipboard-pen', permission: 'projects.request_form.view' },
    { to: '/projects/approve', title: 'Approve time', icon: 'i-lucide-clipboard-check', permission: 'projects.time.approve' },
    { to: '/projects/timeline', title: 'Timeline', icon: 'i-lucide-chart-gantt', permission: 'projects.task.view' },
    { to: '/projects/sprints', title: 'Sprints and backlog', icon: 'i-lucide-iteration-cw', permission: 'projects.sprint.view' },
    { to: '/projects/team', title: 'Team plan', icon: 'i-lucide-users', permission: 'projects.booking.view' },
    { to: '/projects/settings', title: 'Project settings', icon: 'i-lucide-sliders-horizontal', permission: 'projects.settings.manage' },
  ],
  routes: [
    { path: '/my-time', meta: { full: true }, component: () => import('./MyTimePage.vue') },
    { path: '/projects/week', component: () => import('./WeekPage.vue') },
    { path: '/projects/approve', component: () => import('./ApprovePage.vue') },
    { path: '/projects/timeline/:id?', component: () => import('./TimelinePage.vue') },
    { path: '/projects/sprints/:id?', component: () => import('./SprintsPage.vue') },
    { path: '/projects/ask/:id?', component: () => import('./AskPage.vue') },
    { path: '/open/ask/:code', meta: { open: 'page' }, component: () => import('./OpenAskPage.vue') },
    { path: '/open/project/:token', meta: { open: 'page' }, component: () => import('./OpenProjectPage.vue') },
    { path: '/projects/work/:id', component: () => import('./WorkPage.vue') },
    { path: '/projects/team', component: () => import('./TeamPage.vue') },
    { path: '/projects/settings', component: () => import('./SettingsPage.vue') },
  ],
} satisfies WebModule
