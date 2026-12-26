import { createRouter, createWebHistory } from 'vue-router'
import { webModules } from './modules'
import { me } from './session'

declare module 'vue-router' {
  interface RouteMeta {
    /** Works without signing in. */
    open?: boolean | 'page'
    /** Fills the whole screen, without the menu. */
    full?: boolean
  }
}

export const router = createRouter({
  history: createWebHistory(),
  // Back returns to where you were. A new page starts at the top, and a filter in the address moves nothing.
  scrollBehavior: (to, from, saved) => saved ?? (to.path === from.path || to.hash ? false : { top: 0 }),
  routes: [
    ...webModules.flatMap((m) => m.routes ?? []),
    { path: '/r/:type/:id?', component: () => import('./records/RecordRoute.vue') },
    { path: '/open/:token', meta: { open: 'page' }, component: () => import('./OpenPage.vue') },
    { path: '/import/:type', name: 'import', component: () => import('./records/RecordRoute.vue') },
    { path: '/:rest(.*)*', component: () => import('./NotFound.vue') },
  ],
})

router.beforeEach((to) => {
  if (!to.meta.open && !me.value) return { path: '/sign-in', query: to.fullPath === '/' ? {} : { next: to.fullPath } }
})
