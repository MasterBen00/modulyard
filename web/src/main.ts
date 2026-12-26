import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { createApp } from 'vue'
import ui from '@nuxt/ui/vue-plugin'
import App from './core/App.vue'
import { onSignedOut } from './core/api'
import { router } from './core/router'
import { loadSession, me } from './core/session'
import './core/style.css'
import { applyTheme } from './core/theme'

applyTheme()
const queryClient = new QueryClient({ defaultOptions: { queries: { retry: 1 } } })
onSignedOut(() => {
  me.value = null
  queryClient.clear()
  void router.push({ path: '/sign-in', query: { next: router.currentRoute.value.fullPath } })
})

loadSession().then(
  () => createApp(App).use(router).use(ui).use(VueQueryPlugin, { queryClient }).mount('#app'),
  () => {
    document.getElementById('app')!.innerHTML =
      '<main style="max-width:36rem;margin:20vh auto;padding:0 1.25rem"><h1 style="font-size:1.5rem;font-weight:600">The server is not answering</h1><p style="margin-top:.5rem">Wait a moment, then reload this page.</p></main>'
  },
)
