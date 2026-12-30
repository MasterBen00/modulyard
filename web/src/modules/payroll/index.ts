import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'payroll',
  title: 'Payroll',
  icon: 'i-lucide-hand-coins',
  order: 490,
  group: 'People',
  firstSteps: [
    { type: 'payroll.structure', title: 'Set up the pay', text: 'Basic pay, allowances and what is taken off.' },
    { type: 'payroll.run', title: 'Run the first payroll', text: 'Check the payslips before you approve.' },
  ],
  icons: {
    'payroll.run': 'i-lucide-calendar-check-2', 'payroll.payslip': 'i-lucide-receipt-text', 'payroll.input': 'i-lucide-list-plus', 'payroll.loan': 'i-lucide-piggy-bank', 'payroll.tax_profile': 'i-lucide-user-round-cog',
    'payroll.fund': 'i-lucide-piggy-bank', 'payroll.fund_move': 'i-lucide-coins', 'payroll.leaving_rule': 'i-lucide-door-open', 'payroll.structure': 'i-lucide-layers', 'payroll.structure_use': 'i-lucide-calendar-range', 'payroll.rate': 'i-lucide-percent', 'payroll.input_kind': 'i-lucide-tags', 'payroll.tax_group': 'i-lucide-users-round', 'payroll.tax_rule': 'i-lucide-landmark',
  },
  panels: {
    'payroll.loan': defineAsyncComponent(() => import('./LoanPanel.vue')),
    'hr.employee': defineAsyncComponent(() => import('./EmployeePay.vue')),
  },
  links: [
    { to: '/payroll/me', title: 'My payslips', icon: 'i-lucide-wallet', permission: 'payroll.self.create', first: true },
    { to: '/payroll/settings', title: 'Payroll settings', icon: 'i-lucide-sliders-horizontal', permission: 'payroll.settings.manage' },
  ],
  routes: [
    { path: '/payroll/me', component: () => import('./MyPage.vue') },
    { path: '/payroll/settings', component: () => import('./SettingsPage.vue') },
    { path: '/payroll/leaving/:id', component: () => import('./LeavingPage.vue') },
    // These three show more than a form can. The message about a new payslip leads to the second, also for people who may not open lists of payroll.
    { path: '/r/:type(payroll\\.run)/:id', component: () => import('./RunRoute.vue') },
    { path: '/r/:type(payroll\\.payslip)/:id', component: () => import('./SlipPage.vue') },
    { path: '/r/:type(payroll\\.structure)/:id', component: () => import('./StructureRoute.vue') },
  ],
} satisfies WebModule
