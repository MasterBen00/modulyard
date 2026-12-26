import { computed, onBeforeUnmount, ref, watch, type Ref } from 'vue'
import { formatNumber } from '../../core/format'
import { subtract } from './money'
import { amount, bill, phase, start, sums } from './till'
import type { Receipt } from './types'

/** What the customer may see. Never a name, a note or what the cashier is told. */
export interface Shown {
  company: string
  lines: { name: string; quantity: string; amount: string }[]
  tax: string | null
  total: string
  done: { total: string; change: string | null } | null
}

const channel = () => new BroadcastChannel('modulyard-till-customer')

/** The till tells another window of the same browser what is on the bill. It works without a connection. */
export function useCustomerScreen(receipt: Ref<{ receipt: Receipt; fresh: boolean } | null>) {
  const line = channel()
  const shown = computed<Shown | null>(() => {
    if (phase.value !== 'open') return null
    const paid = receipt.value?.fresh ? receipt.value.receipt : null
    const cash = paid?.payments.find((p) => p.received && Number(p.received) > Number(p.amount))
    return {
      company: start.value?.company.name ?? '',
      lines: bill.value.lines.map((l, i) => ({ name: l.name, quantity: `${formatNumber(l.quantity)} ${l.symbol}`.trim(), amount: amount(sums.value.lines[i]!.shown) })),
      tax: bill.value.included || !Number(sums.value.tax) ? null : amount(sums.value.tax),
      total: amount(sums.value.total),
      done: paid ? { total: amount(paid.total), change: cash ? amount(subtract(cash.received!, cash.amount)) : null } : null,
    }
  })
  const tell = () => line.postMessage(JSON.stringify(shown.value))
  watch(shown, tell)
  line.onmessage = (e) => { if (e.data === 'hello') tell() }
  onBeforeUnmount(() => { line.postMessage('null'); line.close() })
}

export function useTillScreen() {
  const shown = ref<Shown | null>(null)
  const line = channel()
  line.onmessage = (e) => { if (e.data !== 'hello') shown.value = JSON.parse(e.data as string) as Shown | null }
  line.postMessage('hello')
  onBeforeUnmount(() => line.close())
  return shown
}
