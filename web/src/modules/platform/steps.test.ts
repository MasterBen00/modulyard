import { describe, expect, it } from 'vitest'
import { groupsOf } from './steps'

const crm = { key: 'crm', title: 'CRM', icon: 'x', firstSteps: [{ type: 'crm.lead', title: 'Lead', text: 'Why' }, { type: 'crm.deal', title: 'Deal', text: 'Why', to: '/deals' }] }

describe('first steps', () => {
  it('shows only what can be added, and what is done', () => {
    const [company, sell] = groupsOf([crm, { key: 'reports', title: 'Reports', icon: 'y' }], new Set(['crm.lead', 'crm.deal']), new Set(['crm.deal']), { setupDone: true, people: false })
    expect(company!.steps.map((s) => s.done)).toEqual([true, false])
    expect(sell!.steps.map((s) => [s.to, s.done])).toEqual([['/r/crm.lead/new', false], ['/deals', true]])
  })
  it('puts what others need first', () => {
    const [company] = groupsOf([{ ...crm, firstSteps: [{ type: 'crm.lead', title: 'Lead', text: 'Why', early: true }] }], new Set(['crm.lead']), new Set(), { setupDone: true, people: false })
    expect(company!.steps.map((s) => s.key)).toEqual(['setup', 'crm.lead', 'people'])
  })
  it('leaves out a module whose records this company cannot add', () => {
    expect(groupsOf([crm], new Set(), new Set(), { setupDone: false, people: false })).toHaveLength(1)
  })
})
