import { defineAsyncComponent } from 'vue'
import type { WebModule } from '../../core/modules'

export default {
  key: 'gym',
  title: 'Gym',
  icon: 'i-lucide-dumbbell',
  order: 335,
  group: 'Services',
  firstSteps: [
    { type: 'gym.programme', title: 'Write a training programme', text: 'Use it again for every member.' },
    { type: 'gym.member', title: 'Add a member', text: 'They get a page of their own to train with.' },
  ],
  icons: {
    'gym.member': 'i-lucide-id-card', 'gym.trial': 'i-lucide-sparkles', 'gym.care': 'i-lucide-message-circle-heart', 'gym.plan': 'i-lucide-clipboard-list', 'gym.workout': 'i-lucide-activity', 'gym.measure': 'i-lucide-ruler', 'gym.goal': 'i-lucide-target',
    'gym.health': 'i-lucide-heart-pulse', 'gym.challenge': 'i-lucide-trophy', 'gym.rent': 'i-lucide-key-round', 'gym.locker': 'i-lucide-lock', 'gym.programme': 'i-lucide-book-open', 'gym.exercise': 'i-lucide-dumbbell', 'gym.question': 'i-lucide-circle-help',
  },
  panels: {
    'gym.member': defineAsyncComponent(() => import('./MemberPanel.vue')),
    'gym.programme': defineAsyncComponent(() => import('./ProgrammePanel.vue')),
    'gym.challenge': defineAsyncComponent(() => import('./ChallengePanel.vue')),
    'gym.trial': defineAsyncComponent(() => import('./TrialPanel.vue')),
    'gym.workout': defineAsyncComponent(() => import('./ReplyPanel.vue')),
  },
  links: [
    { to: '/gym/desk', title: 'Front desk', icon: 'i-lucide-door-open', permission: 'gym.desk.work', first: true },
    { to: '/gym/train', title: 'My members', icon: 'i-lucide-dumbbell', permission: 'gym.workout.view', first: true },
    { to: '/gym/care', title: 'Who may leave', icon: 'i-lucide-heart-handshake', permission: 'gym.care.view', first: true },
    { to: '/gym/lockers', title: 'Locker room', icon: 'i-lucide-grid-3x3', permission: 'gym.locker.view' },
    { to: '/gym/settings', title: 'Gym settings', icon: 'i-lucide-sliders-horizontal', permission: 'gym.settings.manage' },
  ],
  routes: [
    { path: '/gym/desk', component: () => import('./DeskPage.vue') },
    { path: '/gym/train', component: () => import('./TrainPage.vue') },
    { path: '/gym/train/:member', component: () => import('./WorkoutPage.vue') },
    { path: '/gym/care', component: () => import('./CarePage.vue') },
    { path: '/gym/lockers', component: () => import('./LockersPage.vue') },
    { path: '/gym/settings', component: () => import('./SettingsPage.vue') },
    { path: '/train/:company', meta: { open: 'page' }, component: () => import('./OpenGymPage.vue') },
    { path: '/train/:company/:key', meta: { open: 'page' }, component: () => import('./OpenTrainPage.vue') },
  ],
} satisfies WebModule
