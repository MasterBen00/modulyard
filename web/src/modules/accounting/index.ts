import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

const order = defineAsyncComponent(() => import('./OrderDocumentsPanel.vue'))
const cheque = defineAsyncComponent(() => import('./ChequePanel.vue'))
const document = defineAsyncComponent(() => import('./DocumentPanel.vue'))

export default {
  key: 'accounting',
  title: 'Accounting',
  icon: 'i-lucide-landmark',
  order: 500,
  group: 'Money and control',
  firstSteps: [
    { type: 'accounting.account', title: 'Set up the money', text: 'Accounts, taxes and invoices need this once.', to: '/accounting/settings', early: true },
    { type: 'accounting.invoice', title: 'Send an invoice', text: 'The customer can pay it online.' },
    { type: 'accounting.bill', title: 'Write down a bill', text: 'Upload it and it is read for you.', to: '/accounting/read-bill' },
  ],
  icons: {
    'accounting.tax_return': 'i-lucide-file-check-2', 'accounting.withholding_certificate': 'i-lucide-stamp', 'accounting.tax_form': 'i-lucide-table-properties',
    'accounting.invoice': 'i-lucide-receipt-text', 'accounting.receipt': 'i-lucide-hand-coins', 'accounting.bill': 'i-lucide-file-input', 'accounting.supplier_payment': 'i-lucide-banknote-arrow-up',
    'accounting.payment_run': 'i-lucide-list-checks', 'accounting.cash_entry': 'i-lucide-wallet', 'accounting.transfer': 'i-lucide-arrow-left-right', 'accounting.entry': 'i-lucide-notebook-pen',
    'accounting.account': 'i-lucide-list-tree', 'accounting.cost_centre': 'i-lucide-tag', 'accounting.exchange_rate': 'i-lucide-coins', 'accounting.statement_layout': 'i-lucide-layout-list', 'accounting.item_accounts': 'i-lucide-route', 'accounting.withholding': 'i-lucide-scissors',
    'accounting.cheque_paper': 'i-lucide-printer', 'accounting.budget': 'i-lucide-target', 'accounting.payment_plan': 'i-lucide-calendar-range', 'accounting.debt_reserve': 'i-lucide-umbrella', 'accounting.repeat': 'i-lucide-repeat', 'accounting.guarantee': 'i-lucide-landmark', 'accounting.cheque_in': 'i-lucide-ticket-check', 'accounting.cheque_out': 'i-lucide-pen-line', 'accounting.loan': 'i-lucide-handshake', 'accounting.spread': 'i-lucide-calendar-range', 'accounting.close_step': 'i-lucide-list-checks',
    'accounting.online_payment': 'i-lucide-credit-card', 'accounting.online_refund': 'i-lucide-undo-2', 'accounting.online_payout': 'i-lucide-banknote-arrow-down',
  },
  panels: {
    'purchasing.order': order, 'sales.order': order, 'inventory.receipt': order, 'inventory.delivery': order, 'purchasing.service_receipt': order,
    'accounting.invoice': document, 'accounting.bill': document, 'accounting.receipt': document, 'accounting.supplier_payment': document,
    'contacts.contact': defineAsyncComponent(() => import('./OwnCompanyPanel.vue')),
    'accounting.budget': defineAsyncComponent(() => import('./BudgetPanel.vue')), 'accounting.close_step': defineAsyncComponent(() => import('./CloseStepPanel.vue')),
    'accounting.payment_run': defineAsyncComponent(() => import('./BankListPanel.vue')),
    'accounting.cheque_out': cheque, 'accounting.cheque_paper': cheque,
    'accounting.entry': defineAsyncComponent(() => import('./EntryPanel.vue')), 'accounting.account': defineAsyncComponent(() => import('./AccountPanel.vue')),
  },
  links: [
    { to: '/accounting/read-bill', title: 'Read a bill', icon: 'i-lucide-scan-text', permission: 'accounting.bill.create' },
    { to: '/accounting/bank', title: 'Bank matching', icon: 'i-lucide-git-compare-arrows', permission: 'accounting.bank.match' },
    { to: '/accounting/months', title: 'Close months', icon: 'i-lucide-calendar-check', permission: 'accounting.books.close' },
    { to: '/accounting/own-companies', title: 'Between your companies', icon: 'i-lucide-building-2', permission: 'accounting.reports.view' },
    { to: '/accounting/settings', title: 'Accounting settings', icon: 'i-lucide-sliders-horizontal', permission: 'accounting.settings.manage' },
  ],
  routes: [
    { path: '/accounting/read-bill', component: () => import('./ReadBillPage.vue') },
    { path: '/accounting/bank', component: () => import('./BankPage.vue') },
    { path: '/accounting/months', component: () => import('./MonthsPage.vue') },
    { path: '/accounting/own-companies', component: () => import('./OwnCompaniesPage.vue') },
    { path: '/accounting/settings', component: () => import('./SettingsPage.vue') },
  ],
} satisfies WebModule
