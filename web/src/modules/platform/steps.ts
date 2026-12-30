import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get, post } from '../../core/api'
import { webModules, type WebModule } from '../../core/modules'
import { me } from '../../core/session'
import { typesQuery } from '../../core/records/types'

export interface Step { key: string; title: string; text: string; to: string; done: boolean }
export interface StepGroup { key: string; title: string; icon: string; steps: Step[] }
interface Answer { hidden: boolean; begun: string[]; people: boolean }

/** The steps of the modules this company uses. A kind of record that nobody can add by hand is left out. */
export function groupsOf(modules: Pick<WebModule, 'key' | 'title' | 'icon' | 'firstSteps'>[], addable: Set<string>, begun: Set<string>, start: { setupDone: boolean; people: boolean }): StepGroup[] {
  const made = (m: Pick<WebModule, 'firstSteps'>, early: boolean) => (m.firstSteps ?? []).filter((s) => !!s.early === early && addable.has(s.type)).map((s) => ({ key: s.type, title: s.title, text: s.text, to: s.to ?? `/r/${s.type}/new`, done: begun.has(s.type) }))
  const first: StepGroup = { key: 'start', title: 'Your company', icon: 'i-lucide-building', steps: [
    { key: 'setup', title: 'Check your company', text: 'Its address, currency and the parts you use.', to: '/setup', done: start.setupDone },
    ...modules.flatMap((m) => made(m, true)),
    { key: 'people', title: 'Invite somebody', text: 'Choose a role, so they see only what they need.', to: '/settings/members', done: start.people },
  ] }
  return [first, ...modules.flatMap((m) => {
    const steps = made(m, false)
    return steps.length ? [{ key: m.key, title: m.title, icon: m.icon, steps }] : []
  })]
}

/** Only an owner has first steps. Everybody else gets nothing, and nothing is asked. */
export function useFirstSteps() {
  const client = useQueryClient()
  const mine = computed(() => !!me.value?.companyId && me.value.owner && !me.value.trialOf)
  const types = useQuery({ ...typesQuery, enabled: mine })
  const addable = computed(() => new Set((types.data.value ?? []).filter((t) => t.canCreate).map((t) => t.key)))
  const asked = computed(() => webModules.flatMap((m) => m.firstSteps ?? []).map((s) => s.type).filter((t) => addable.value.has(t)))
  // Under 'list', so that it is asked again after any record was saved.
  const { data, error } = useQuery({ queryKey: computed(() => ['list', 'first-steps', asked.value.join()]), queryFn: () => get<Answer>(`/api/first-steps?types=${asked.value.join()}`), enabled: computed(() => mine.value && !!types.data.value) })
  const groups = computed(() => (data.value ? groupsOf(webModules, addable.value, new Set(data.value.begun), { setupDone: !!me.value?.company?.setupDone, people: data.value.people }) : []))
  const all = computed(() => groups.value.flatMap((g) => g.steps))
  const done = computed(() => all.value.filter((s) => s.done).length)
  async function hide(hidden: boolean) {
    await post('/api/first-steps/hide', { hidden })
    await client.invalidateQueries({ queryKey: ['list', 'first-steps'] })
  }
  return { mine, groups, all, done, error, hidden: computed(() => !!data.value?.hidden), hide }
}
