import { useQueryClient } from '@tanstack/vue-query'
import { useRouter } from 'vue-router'
import { post } from './api'
import { loadSession, me } from './session'
import { attempt } from './ui/toast'

/** Where signing in through a company's own service begins. */
export const throughCompany = (companyId: string, to = '/') => `/api/open/sso/${companyId}?next=${encodeURIComponent(to)}`

/** Goes to another company of the same person. */
export function useChooseCompany() {
  const client = useQueryClient()
  const router = useRouter()
  return (companyId: string, to = '/') => attempt(async () => {
    if (me.value?.companies.find((c) => c.id === companyId)?.signIn) {
      location.assign(throughCompany(companyId, to))
      return
    }
    await post('/api/companies/choose', { companyId })
    // Nothing from the other company may stay on screen. Clearing alone is not enough: the menu and the alerts stay open and would keep what they had.
    client.removeQueries({ type: 'inactive' })
    void client.resetQueries()
    await loadSession()
    await router.push(to)
  })
}
