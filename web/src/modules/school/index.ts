import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'school',
  title: 'School',
  icon: 'i-lucide-school',
  order: 334,
  group: 'Services',
  firstSteps: [
    { type: 'school.year', title: 'Add a school year', text: 'Classes and terms belong to a year.' },
    { type: 'school.class', title: 'Make a class', text: 'With its teacher and room.' },
    { type: 'school.student', title: 'Add a student', text: 'With their family and class.' },
  ],
  icons: {
    'school.student': 'i-lucide-user-round', 'school.enrolment': 'i-lucide-calendar-check', 'school.application': 'i-lucide-inbox', 'school.absence': 'i-lucide-thermometer', 'school.behaviour': 'i-lucide-star', 'school.letter': 'i-lucide-scroll-text',
    'school.class': 'i-lucide-users', 'school.course': 'i-lucide-book-open', 'school.exam': 'i-lucide-pencil-line', 'school.report_card': 'i-lucide-award', 'school.homework': 'i-lucide-notebook-pen', 'school.notice': 'i-lucide-megaphone', 'school.away': 'i-lucide-user-x', 'school.not_free': 'i-lucide-calendar-off',
    'school.year': 'i-lucide-calendar-range', 'school.holiday': 'i-lucide-sun', 'school.period': 'i-lucide-clock', 'school.level': 'i-lucide-layers', 'school.subject': 'i-lucide-shapes', 'school.scale': 'i-lucide-ruler', 'school.fee_plan': 'i-lucide-tags',
  },
  panels: {
    'school.student': defineAsyncComponent(() => import('./StudentPanel.vue')),
    'school.enrolment': defineAsyncComponent(() => import('./YearPanel.vue')),
    'school.application': defineAsyncComponent(() => import('./ApplicationPanel.vue')),
    'school.class': defineAsyncComponent(() => import('./ClassPanel.vue')),
    'school.exam': defineAsyncComponent(() => import('./ExamPanel.vue')),
    'school.homework': defineAsyncComponent(() => import('./HomeworkPanel.vue')),
    'school.notice': defineAsyncComponent(() => import('./NoticePanel.vue')),
  },
  links: [
    { to: '/school/day', title: 'School day', icon: 'i-lucide-school', permission: 'school.class.view', first: true },
    { to: '/school/marks', title: 'Marks', icon: 'i-lucide-pencil-line', permission: 'school.exam.view', first: true },
    { to: '/school/timetable', title: 'Timetable', icon: 'i-lucide-calendar-days', permission: 'school.class.view', first: true },
    { to: '/school/cover', title: 'Cover for teachers', icon: 'i-lucide-user-check', permission: 'school.timetable.manage' },
    { to: '/school/move', title: 'Next school year', icon: 'i-lucide-graduation-cap', permission: 'school.classes.move' },
    { to: '/school/settings', title: 'School settings', icon: 'i-lucide-sliders-horizontal', permission: 'school.settings.manage' },
  ],
  routes: [
    { path: '/school/day', component: () => import('./DayPage.vue') },
    { path: '/school/register/:klass', component: () => import('./RegisterPage.vue') },
    { path: '/school/marks', component: () => import('./MarksPage.vue') },
    { path: '/school/timetable', component: () => import('./TimetablePage.vue') },
    { path: '/school/cover', component: () => import('./CoverPage.vue') },
    { path: '/school/move', component: () => import('./MovePage.vue') },
    { path: '/school/settings', component: () => import('./SettingsPage.vue') },
    { path: '/apply/:company', meta: { open: 'page' }, component: () => import('./OpenApplyPage.vue') },
    { path: '/family/:company/:key', meta: { open: 'page' }, component: () => import('./OpenFamilyPage.vue') },
  ],
} satisfies WebModule
