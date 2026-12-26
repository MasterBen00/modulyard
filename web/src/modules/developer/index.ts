import type { WebModule } from '../../core/modules'

// Only for whoever builds this app. Delete this folder when you do not need it: nothing else uses it.
export default {
  key: 'developer',
  title: 'Developer',
  icon: 'i-lucide-code-xml',
  order: 1100,
  group: 'Manage',
  links: [
    { to: '/developer/work', title: 'Live work', icon: 'i-lucide-activity', permission: 'owner' },
    { to: '/developer/parts', title: 'Screen parts', icon: 'i-lucide-component', permission: 'owner' },
    { to: '/developer/theme', title: 'Theme builder', icon: 'i-lucide-palette', permission: 'owner' },
  ],
  routes: [
    { path: '/developer/work', component: () => import('./WorkPage.vue') },
    { path: '/developer/parts', component: () => import('./PartsPage.vue') },
    { path: '/developer/theme', component: () => import('./ThemePage.vue') },
  ],
} satisfies WebModule
