import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'documents',
  title: 'Documents',
  icon: 'i-lucide-folder-open',
  order: 160,
  group: 'Work together',
  firstSteps: [
    { type: 'documents.page', title: 'Write a page', text: 'How you work, where the team finds it.' },
  ],
  icons: { 'documents.clause': 'i-lucide-text-quote', 'documents.page': 'i-lucide-book-open-text', 'documents.contract': 'i-lucide-file-signature', 'documents.policy': 'i-lucide-book-check', 'documents.folder': 'i-lucide-folder', 'documents.document': 'i-lucide-file-text', 'documents.signing': 'i-lucide-pen-line', 'documents.template': 'i-lucide-file-pen-line', 'documents.type': 'i-lucide-tag' },
  panels: {
    'documents.signing': defineAsyncComponent(() => import('./SigningPanel.vue')),
    'documents.document': defineAsyncComponent(() => import('./DocumentPanel.vue')), 'documents.folder': defineAsyncComponent(() => import('./FolderPanel.vue')),
    'documents.template': defineAsyncComponent(() => import('./TemplatePanel.vue')), '*': defineAsyncComponent(() => import('./RecordPanel.vue')),
  },
  links: [{ to: '/documents/wiki', title: 'Wiki', icon: 'i-lucide-book-open-text', permission: 'documents.page.view' }, { to: '/documents/policies', title: 'Policies to read', icon: 'i-lucide-book-check', permission: 'documents.document.view' }, { to: '/documents/bin', title: 'Recycle bin', icon: 'i-lucide-trash-2', permission: 'documents.document.view' }],
  routes: [
    { path: '/r/documents.folder', component: () => import('./FoldersPage.vue') },
    { path: '/documents/wiki/:id?', component: () => import('./WikiPage.vue') },
    { path: '/documents/policies', component: () => import('./PoliciesPage.vue') },
    { path: '/r/documents.reading/:id', redirect: '/documents/policies' },
    { path: '/documents/bin', component: () => import('./BinPage.vue') },
    { path: '/open/sign/:token', meta: { open: 'page' }, component: () => import('./SignPage.vue') },
    { path: '/open/signed/:check', meta: { open: 'page' }, component: () => import('./SignedPage.vue') },
    { path: '/open/files/:token', meta: { open: 'page' }, component: () => import('./SendFilesPage.vue') },
    { path: '/open/document/:token', meta: { open: 'page' }, component: () => import('./SharedPage.vue') },
  ],
} satisfies WebModule
