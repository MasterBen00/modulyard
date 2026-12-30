import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'learning',
  title: 'Learning',
  icon: 'i-lucide-graduation-cap',
  order: 485,
  group: 'People',
  firstSteps: [
    { type: 'learning.course', title: 'Make a course', text: 'Lessons and a test, for staff or customers.' },
  ],
  icons: {
    'learning.course': 'i-lucide-book-open', 'learning.path': 'i-lucide-route', 'learning.rule': 'i-lucide-user-round-check', 'learning.bank': 'i-lucide-library', 'learning.question': 'i-lucide-circle-help', 'learning.enrolment': 'i-lucide-users-round',
    'learning.offer': 'i-lucide-tag', 'learning.purchase': 'i-lucide-ticket-check', 'learning.badge': 'i-lucide-medal', 'learning.class': 'i-lucide-school', 'learning.session': 'i-lucide-calendar-days', 'learning.attempt': 'i-lucide-list-checks', 'learning.assignment': 'i-lucide-file-pen-line', 'learning.certificate': 'i-lucide-award',
  },
  panels: {
    'learning.course': defineAsyncComponent(() => import('./CoursePanel.vue')), 'learning.bank': defineAsyncComponent(() => import('./BankPanel.vue')), 'learning.enrolment': defineAsyncComponent(() => import('./EnrolmentPanel.vue')),
    'learning.session': defineAsyncComponent(() => import('./SessionPanel.vue')), 'learning.attempt': defineAsyncComponent(() => import('./MarkPanel.vue')), 'learning.assignment': defineAsyncComponent(() => import('./MarkPanel.vue')),
    'learning.certificate': defineAsyncComponent(() => import('./CertificatePanel.vue')),
  },
  links: [
    { to: '/learning/my', title: 'My learning', icon: 'i-lucide-graduation-cap', permission: 'learning.own.edit', first: true },
    { to: '/learning/offline', title: 'Lessons without a connection', icon: 'i-lucide-smartphone', permission: 'learning.own.edit' },
    { to: '/learning/marking', title: 'Marking', icon: 'i-lucide-pencil-line', permission: 'learning.assignment.edit', first: true },
    { to: '/learning/questions', title: 'Learner questions', icon: 'i-lucide-message-circle-question', permission: 'learning.course.edit', first: true },
    { to: '/learning/skills', title: 'Skills to learn', icon: 'i-lucide-target', permission: 'learning.reports.view' },
    { to: '/learning/settings', title: 'Learning settings', icon: 'i-lucide-sliders-horizontal', permission: 'learning.settings.manage' },
  ],
  routes: [
    { path: '/learning/my', component: () => import('./LearnerHome.vue') },
    { path: '/learning/offline', meta: { full: true }, component: () => import('./OfflineLessons.vue') },
    { path: '/learning/my/:enrolment', component: () => import('./LearnerCourse.vue') },
    { path: '/learning/courses/:id', component: () => import('./CoursePage.vue') },
    { path: '/learning/skills', component: () => import('./SkillGapsPage.vue') },
    { path: '/learning/questions', component: () => import('./TalkPage.vue') },
    { path: '/learning/marking', component: () => import('./MarkingPage.vue') },
    { path: '/learning/marking/:kind(attempt|assignment)/:id', component: () => import('./MarkPage.vue') },
    { path: '/learning/settings', component: () => import('./SettingsPage.vue') },
    { path: '/open/learning/courses/:code', meta: { open: 'page' }, component: () => import('./RegisterPage.vue') },
    { path: '/open/learning/places/:token', meta: { open: 'page' }, component: () => import('./PlacesPage.vue') },
    { path: '/open/learning/confirm/:token', meta: { open: 'page' }, component: () => import('./ConfirmPage.vue') },
    { path: '/open/learning/check/:company/:code?', meta: { open: 'page' }, component: () => import('./CheckPage.vue') },
    { path: '/open/learning/:token', meta: { open: 'page' }, component: () => import('./LearnerHome.vue') },
    { path: '/open/learning/:token/:enrolment', meta: { open: 'page' }, component: () => import('./LearnerCourse.vue') },
  ],
} satisfies WebModule
