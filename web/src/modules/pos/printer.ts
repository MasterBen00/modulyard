import { formatMoment, formatMoney, formatNumber } from '../../core/format'
import { short, subtract } from './money'
import type { Receipt, Start } from './types'

// Receipt printers that speak ESC/POS, connected by USB serial. The browser asks the person once which port to use.
interface Port { open(options: { baudRate: number }): Promise<void>; writable: WritableStream<Uint8Array> | null }
interface Serial { getPorts(): Promise<Port[]>; requestPort(): Promise<Port> }
const serial = (navigator as unknown as { serial?: Serial }).serial
export const canConnect = !!serial
let port: Port | null = null

export async function connect(ask: boolean): Promise<boolean> {
  if (!serial) return false
  port ??= (await serial.getPorts())[0] ?? (ask ? await serial.requestPort() : null)
  if (port && !port.writable) await port.open({ baudRate: 9600 })
  return !!port
}
async function write(bytes: number[]) {
  if (!port?.writable) throw new Error('Connect the receipt printer first.')
  const writer = port.writable.getWriter()
  try { await writer.write(new Uint8Array(bytes)) } finally { writer.releaseLock() }
}
export const connected = () => !!port
/** The cash drawer hangs on the printer, which opens it. */
export const openDrawer = () => write([27, 112, 0, 25, 250])
export const printDirect = (receipt: Receipt, start: Start, width = 42) => write([27, 64, ...bytes(receiptLines(receipt, start, width).join('\n')), 10, 10, 10, 10, 29, 86, 66, 0])

/** Such printers know only plain letters without a code page, so others lose their accents. */
const bytes = (text: string) => [...text.normalize('NFKD').replace(/[\u0300-\u036f]/g, '').replace(/[^\n\x20-\x7e]/g, '?')].map((c) => c.charCodeAt(0))

/** The left text is cut before the amount is. */
export function columns(left: string, right: string, width: number) {
  const space = width - right.length - 1
  return `${left.slice(0, space).padEnd(space)} ${right}`
}
export const quantityText = (l: Receipt['lines'][number]) => `${formatNumber(short(l.quantity))}${l.symbol ? ` ${l.symbol}` : ''} x ${formatMoney(l.price)}${l.discount && Number(l.discount) ? `, less ${formatNumber(l.discount)}%` : ''}`
export function receiptLines(r: Receipt, start: Start, width: number): string[] {
  const middle = (t: string) => `${' '.repeat(Math.max(0, Math.floor((width - t.length) / 2)))}${t}`
  const line = '-'.repeat(width)
  return [
    middle(start.company.name), ...(start.company.details?.split('\n').filter(Boolean).map((d) => middle(d.trim())) ?? []), '',
    Number(r.total) < 0 ? 'RETURN' : '', columns(r.number, formatMoment(r.soldAt), width), r.cashier && `Cashier: ${r.cashier}`, r.customer && `Customer: ${r.customer}`, line,
    ...r.lines.flatMap((l) => [l.description, columns(`  ${quantityText(l)}`, formatMoney(l.amount), width), l.note ? `  ${l.note}` : '']), line,
    Number(r.tax) ? columns(r.included ? 'Tax in the prices' : 'Tax', formatMoney(r.tax), width) : '', Number(r.rounding) ? columns('Rounding', formatMoney(r.rounding), width) : '',
    columns(`TOTAL ${start.company.currency}`, formatMoney(r.total), width), '',
    ...r.payments.flatMap((p) => [columns(p.name + (p.reference ? ` ${p.reference}` : ''), formatMoney(p.received ?? p.amount), width), p.received && Number(p.received) !== Number(p.amount) ? columns('Change', formatMoney(subtract(p.received, p.amount)), width) : '']),
    start.settings.receiptNote ? '' : null, ...(start.settings.receiptNote?.split('\n').map(middle) ?? []),
  ].filter((t): t is string => t !== null && t !== '' && t !== undefined)
}
