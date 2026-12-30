<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { reactive, ref } from 'vue'
import { get, post, put, remove } from '../../../core/api'
import { formatMoment } from '../../../core/format'
import { loadSession, me } from '../../../core/session'
import { applyTheme, currentTheme } from '../../../core/theme'
import FormField from '../../../core/ui/FormField.vue'
import PageHeader from '../../../core/ui/PageHeader.vue'
import TextField from '../../../core/ui/TextField.vue'
import { useForm } from '../../../core/ui/form'
import { attempt, toast } from '../../../core/ui/toast'
import PasskeysPanel from './PasskeysPanel.vue'
import CalendarPanel from './CalendarPanel.vue'
import PushPanel from './PushPanel.vue'
import StandInPanel from './StandInPanel.vue'

const client = useQueryClient()
const theme = ref(currentTheme())
const password = reactive({ password: '', next: '' })
const change = useForm()
async function savePassword() {
  if (!(await change.submit(() => post('/api/account/password', password)))) return
  password.password = password.next = ''
  toast('Password changed. Other devices are signed out.')
}
const step = useForm()
const current = ref('')
const setup = ref<{ secret: string; link: string } | null>(null)
const code = ref('')
const recovery = ref<string[]>([])
const start = () => step.submit(async () => { setup.value = await post('/api/account/two-step', { password: current.value }); current.value = '' })
const confirm = () => step.submit(async () => {
  recovery.value = (await post<{ recoveryCodes: string[] }>('/api/account/two-step/confirm', { code: code.value })).recoveryCodes
  setup.value = null
  code.value = ''
  await loadSession()
})
const stop = () => step.submit(async () => { await post('/api/account/two-step/stop', { password: current.value }); current.value = ''; recovery.value = []; await loadSession() })
const emailKinds = { MENTION: 'Someone mentions me', COMMENT: 'A comment on something I follow', TASK: 'A task is given to me', REMINDER: 'A task is due', ALERT: 'Something needs attention' }
type EmailKind = keyof typeof emailKinds
const emails = useQuery({ queryKey: ['emails'], queryFn: () => get<EmailKind[]>('/api/notifications/emails'), enabled: !!me.value?.companyId })
async function toggleEmail(kind: EmailKind) {
  const now = emails.data.value ?? []
  await attempt(() => put('/api/notifications/emails', { about: now.includes(kind) ? now.filter((k) => k !== kind) : [...now, kind] }), 'Saved')
  await client.invalidateQueries({ queryKey: ['emails'] })
}
interface Device { id: string; device: string; lastSeenAt: string; current: boolean }
const devices = useQuery({ queryKey: ['devices'], queryFn: () => get<Device[]>('/api/account/devices'), enabled: !me.value?.throughCompany })
const end = async (work: () => Promise<unknown>) => { await attempt(work, 'Signed out'); await client.invalidateQueries({ queryKey: ['devices'] }) }
</script>

<template>
  <PageHeader title="Your account" :note="`${me?.name}, ${me?.email}`" />
  <div class="grid max-w-5xl items-start gap-6 lg:grid-cols-2">
    <section v-if="me?.throughCompany" class="panel p-5 text-sm lg:col-span-2"><p>You signed in through {{ me.company?.name }}. Your password, passkeys and devices can be changed only after signing in with your password. You can choose one with “Forgot password” on the sign-in page.</p></section>
    <section v-if="!me?.emailConfirmed && !me?.throughCompany" class="panel p-5 lg:col-span-2"><h2 class="font-semibold">Confirm your email</h2><p class="mt-1 mb-3 text-sm">We sent a link to {{ me?.email }}.</p><UButton color="neutral" variant="outline"   @click="attempt(() => post('/api/auth/confirm-email/again'), 'Sent')">Send it again</UButton></section>
    <form v-if="!me?.throughCompany" class="panel space-y-4 p-5" novalidate @submit.prevent="savePassword">
      <h2 class="font-semibold">Password</h2>
      <p v-if="change.problem.value && !Object.keys(change.fields.value).length" role="alert" class="text-sm text-bad">{{ change.problem.value }}</p>
      <TextField v-model="password.password" label="Current password" type="password" autocomplete="current-password" />
      <TextField v-model="password.next" label="New password" type="password" autocomplete="new-password" help="At least 10 characters." />
      <p v-for="(text, field) in change.fields.value" :key="field" role="alert" class="text-sm text-bad">{{ text }}</p>
      <UButton type="submit"  :disabled="change.busy.value">Change password</UButton>
    </form>
    <section v-if="!me?.throughCompany" class="panel space-y-4 p-5">
      <h2 class="font-semibold">Two-step login</h2>
      <p v-if="step.problem.value" role="alert" class="text-sm text-bad">{{ step.fields.value.password ?? step.fields.value.code ?? step.problem.value }}</p>
      <div v-if="recovery.length" class="text-sm"><p class="mb-2">It is on. Keep these recovery codes somewhere safe. Each works once if you lose your phone, and they are not shown again.</p><ul class="grid grid-cols-2 gap-1 rounded-md bg-raised p-3 font-mono"><li v-for="c in recovery" :key="c">{{ c }}</li></ul></div>
      <form v-if="setup" class="space-y-4" @submit.prevent="confirm">
        <p class="text-sm">Add this key to your authenticator app, or <a :href="setup.link" class="link">open the app on this device</a>.</p>
        <code class="block rounded-md bg-raised p-3 text-sm break-all select-all">{{ setup.secret }}</code>
        <TextField v-model="code" label="Code from the app" inputmode="numeric" autocomplete="one-time-code" />
        <UButton type="submit"  :disabled="step.busy.value">Turn on</UButton>
      </form>
      <form v-else class="space-y-4" @submit.prevent="me?.twoStepOn ? stop() : start()">
        <p v-if="!recovery.length" class="text-sm">{{ me?.twoStepOn ? 'On. You need a code from your phone to sign in.' : 'Off. Turn it on to ask for a code from your phone as well as your password.' }}</p>
        <TextField v-model="current" label="Your password" type="password" autocomplete="current-password" />
        <UButton type="submit" color="neutral" variant="outline"  :disabled="step.busy.value || !current">{{ me?.twoStepOn ? 'Turn off' : 'Set up' }}</UButton>
      </form>
    </section>
    <PasskeysPanel v-if="!me?.throughCompany" />
    <section v-if="!me?.throughCompany" class="panel p-5">
      <h2 class="mb-2 font-semibold">Devices</h2>
      <ul class="divide-y divide-line text-sm"><li v-for="d in devices.data.value" :key="d.id" class="flex items-center justify-between gap-3 py-2"><span>{{ d.device }}<span class="block text-quiet">{{ d.current ? 'This device' : `Last used ${formatMoment(d.lastSeenAt)}` }}</span></span><UButton color="neutral" variant="ghost" v-if="!d.current" @click="end(() => remove(`/api/account/devices/${d.id}`))">Sign out</UButton></li></ul>
      <UButton color="neutral" variant="outline" v-if="(devices.data.value?.length ?? 0) > 1" class="mt-3" @click="end(() => post('/api/account/devices/end-others'))">Sign out all others</UButton>
    </section>
    <section v-if="me?.companyId" class="panel p-5">
      <h2 class="mb-2 font-semibold">Emails from {{ me.company?.name }}</h2>
      <label v-for="(title, kind) in emailKinds" :key="kind" class="flex items-center gap-3 py-1 text-sm"><input type="checkbox" class="size-4 accent-brand" :checked="emails.data.value?.includes(kind)" :disabled="!emails.data.value" @change="toggleEmail(kind)" />{{ title }}</label>
      <p v-if="!me.emailConfirmed" class="mt-2 text-sm text-quiet">Emails start after you confirm your address.</p>
    </section>
    <PushPanel v-if="me?.companyId" :kinds="emailKinds" />
    <CalendarPanel v-if="me?.companyId" />
    <StandInPanel v-if="me?.companyId" />
    <section class="panel p-5"><FormField v-slot="f" label="Appearance"><select :id="f.id" v-model="theme" class="input" @change="applyTheme(theme)"><option value="system">Same as this device</option><option value="light">Light</option><option value="dark">Dark</option></select></FormField></section>
  </div>
</template>
