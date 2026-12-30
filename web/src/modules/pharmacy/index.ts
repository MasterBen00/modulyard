import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'pharmacy',
  title: 'Pharmacy',
  icon: 'i-lucide-pill',
  order: 353,
  group: 'Services',
  firstSteps: [
    { type: 'pharmacy.medicine', title: 'Add your medicines', text: 'Who may get each one, and what works in it. The checks are only as good as this list.' },
    { type: 'pharmacy.patient', title: 'Add your first patient', text: 'With the day of birth, and the answer to the question about allergies.' },
    { type: 'pharmacy.prescription', title: 'Write down a prescription', text: 'Then make it ready, check it and hand it out.' },
  ],
  icons: {
    'pharmacy.prescription': 'i-lucide-scroll-text', 'pharmacy.fill': 'i-lucide-shopping-bag', 'pharmacy.patient': 'i-lucide-user-round', 'pharmacy.request': 'i-lucide-message-circle-question', 'pharmacy.claim': 'i-lucide-file-stack', 'pharmacy.medicine': 'i-lucide-pill',
    'pharmacy.substance': 'i-lucide-flask-conical', 'pharmacy.interaction': 'i-lucide-git-compare-arrows', 'pharmacy.prescriber': 'i-lucide-stethoscope', 'pharmacy.plan': 'i-lucide-shield-plus', 'pharmacy.fridge': 'i-lucide-refrigerator',
  },
  panels: {
    'pharmacy.prescription': defineAsyncComponent(() => import('./PrescriptionPanel.vue')),
    'pharmacy.fill': defineAsyncComponent(() => import('./FillPanel.vue')),
    'pharmacy.patient': defineAsyncComponent(() => import('./PatientPanel.vue')),
    'pharmacy.request': defineAsyncComponent(() => import('./RequestPanel.vue')),
    'pharmacy.claim': defineAsyncComponent(() => import('./ClaimPanel.vue')),
    'pharmacy.plan': defineAsyncComponent(() => import('./PlanPanel.vue')),
  },
  links: [
    { to: '/pharmacy/counter', title: 'Counter', icon: 'i-lucide-store', permission: 'pharmacy.fill.view', first: true },
    { to: '/pharmacy/book', title: 'Controlled medicines', icon: 'i-lucide-book-lock', permission: 'pharmacy.register.see' },
    { to: '/pharmacy/fridges', title: 'Temperatures', icon: 'i-lucide-thermometer-snowflake', permission: 'pharmacy.fridge.view' },
    { to: '/pharmacy/settings', title: 'Pharmacy settings', icon: 'i-lucide-sliders-horizontal', permission: 'pharmacy.settings.manage' },
  ],
  routes: [
    { path: '/pharmacy/counter', component: () => import('./CounterPage.vue') },
    { path: '/pharmacy/bench/:id', component: () => import('./BenchPage.vue') },
    { path: '/pharmacy/book', component: () => import('./BooksPage.vue') },
    { path: '/pharmacy/book/:id', component: () => import('./BookPage.vue') },
    { path: '/pharmacy/fridges', component: () => import('./FridgesPage.vue') },
    { path: '/pharmacy/settings', component: () => import('./SettingsPage.vue') },
    { path: '/medicines/:company/:key', meta: { open: 'page' }, component: () => import('./OpenMedicinesPage.vue') },
  ],
} satisfies WebModule
