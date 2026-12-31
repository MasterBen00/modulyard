import { QueryClient, VueQueryPlugin } from '@tanstack/vue-query'
import { flushPromises, mount } from '@vue/test-utils'
import { expect, it, vi } from 'vitest'
import { post } from '../../core/api'
import OpeningBalances from './OpeningBalances.vue'

vi.mock('../../core/api', async (importOriginal) => ({ ...await importOriginal<typeof import('../../core/api')>(), post: vi.fn() }))
vi.mock('../../core/ui/toast', () => ({ toast: vi.fn() }))

it('previews the selected files and clears the preview when a file changes', async () => {
  const send = vi.mocked(post)
  send.mockResolvedValue({ debit: '100', credit: '100', problem: null, lines: [] })
  const page = mount(OpeningBalances, {
    global: {
      plugins: [[VueQueryPlugin, { queryClient: new QueryClient() }]],
      stubs: { UButton: { template: '<button><slot /></button>' } },
    },
  })
  const button = (label: string) => page.findAll('button').find((b) => b.text().startsWith(label))
  const choose = async (i: number, name: string) => {
    const input = page.findAll('input[type=file]')[i]!
    Object.defineProperty(input.element, 'files', { configurable: true, value: [new File(['headings'], name)] })
    await input.trigger('change')
  }
  await page.get('input[type=date]').setValue('2026-01-01')
  await choose(0, 'trial.csv')
  await choose(1, 'invoices.xlsx')
  expect(button('Save balances')).toBeUndefined()
  await button('Preview files')!.trigger('click')
  await flushPromises()
  expect(send.mock.calls[0]![0]).toBe('/api/accounting/opening?date=2026-01-01&save=false')
  const preview = send.mock.calls[0]![1] as FormData
  expect((preview.get('file') as File).name).toBe('trial.csv')
  expect((preview.get('invoices') as File).name).toBe('invoices.xlsx')
  expect(button('Save balances')).toBeDefined()

  await choose(2, 'bills.csv')
  expect(button('Save balances')).toBeUndefined()
  send.mockResolvedValueOnce({ debit: '100', credit: '101', problem: 'Some rows need fixing.', lines: [] })
  await button('Preview files')!.trigger('click')
  await flushPromises()
  expect(page.text()).toContain('Some rows need fixing.')
  expect(button('Save balances')).toBeUndefined()
  await button('Preview files')!.trigger('click')
  await flushPromises()
  await button('Save balances')!.trigger('click')
  await flushPromises()
  expect(send.mock.lastCall?.[0]).toBe('/api/accounting/opening?date=2026-01-01&save=true')
  expect(((send.mock.lastCall?.[1] as FormData).get('bills') as File).name).toBe('bills.csv')
  expect(button('Save balances')).toBeUndefined()

  await choose(0, 'trial.csv')
  await choose(1, 'old-selection.xlsx')
  await page.get('input[type=checkbox]').setValue(true)
  await choose(1, 'unpaid.csv')
  await button('Preview files')!.trigger('click')
  await flushPromises()
  const mixed = send.mock.lastCall?.[1] as FormData
  expect((mixed.get('unpaid') as File).name).toBe('unpaid.csv')
  expect(mixed.has('invoices')).toBe(false)
  page.unmount()
})
