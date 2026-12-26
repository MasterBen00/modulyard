import { onBeforeUnmount } from 'vue'
import { useRoute } from 'vue-router'

/** Staff learn inside the app, and customers through a private link. The pages are the same; only the addresses differ. */
export function useLearner() {
  const route = useRoute()
  const token = route.params.token as string | undefined
  if (token) keepPrivate()
  return token ? { outside: true, api: `/api/open/learning/my/${encodeURIComponent(token)}`, home: `/open/learning/${token}` } : { outside: false, api: '/api/m/learning/my', home: '/learning/my' }
}

/** Search engines leave the page out, and links on it do not tell other sites its address. */
export function keepPrivate() {
  const added = [['robots', 'noindex'], ['referrer', 'no-referrer']].map(([name, content]) => Object.assign(document.createElement('meta'), { name, content }))
  document.head.append(...added)
  onBeforeUnmount(() => added.forEach((tag) => tag.remove()))
}
