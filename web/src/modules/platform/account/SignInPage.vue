<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { post } from '../../../core/api'
import { throughCompany } from '../../../core/choose'
import { passkeysWork, usePasskey } from '../../../core/passkeys'
import { demo, loadSession } from '../../../core/session'
import TextField from '../../../core/ui/TextField.vue'
import { useForm } from '../../../core/ui/form'

const route = useRoute()
const router = useRouter()
const { busy, problem, fields, submit } = useForm()
const email = ref('')
const password = ref('')
const code = ref('')
const needsCode = ref(false)
const next = computed(() => (typeof route.query.next === 'string' ? route.query.next : '/'))

// This device remembers through which company somebody came in. The server knows nothing before that.
const KEPT = 'modulyard-sign-in-company'
const read = (): { id: string; name: string } | null => { try { return JSON.parse(localStorage.getItem(KEPT) ?? 'null') } catch { return null } }
const asked = typeof route.query.company === 'string' && /^[0-9a-f-]{36}$/.test(route.query.company) ? route.query.company : null
const kept = read()
const theirs = asked ? { id: asked, name: kept?.id === asked ? kept.name : 'your company' } : kept
const reasons: Record<string, string> = {
  off: 'This company does not use its own sign-in any more.',
  late: 'This took too long, or it began in another window. Try again.',
  refused: 'Your company’s sign-in did not let you in.',
  service: 'Your company’s sign-in does not work at the moment. Try again, or tell whoever looks after it.',
  email: 'Your company’s sign-in did not tell us an email address that is sure to be yours.',
  taken: 'Somebody else already uses this email address here. Ask an owner of the company.',
  stranger: 'You are not a member of this company yet. Ask an owner to invite you.',
  suspended: 'Your access to this company is paused. Ask an owner of the company.',
  full: 'There is no room for one more person in this company’s plan. Ask an owner of the company.',
}
const stopped = typeof route.query.stopped === 'string' ? reasons[route.query.stopped] ?? null : null

async function enter() {
  await loadSession()
  const next = route.query.next
  // Only follow addresses inside this app.
  await router.push(typeof next === 'string' && /^\/(?![/\\])/.test(next) ? next : '/')
}
const signIn = () => submit(async () => {
  const { needsTwoStep } = await post<{ needsTwoStep: boolean }>('/api/auth/sign-in', { email: email.value, password: password.value })
  if (needsTwoStep) needsCode.value = true
  else await enter()
})
const withPasskey = () => submit(async () => {
  const answer = await usePasskey(await post('/api/auth/passkey/start'))
  if (!answer) return
  await post('/api/auth/passkey', { answer })
  await enter()
})
const tryIt = () => submit(async () => {
  await post('/api/auth/demo')
  await enter()
})
const finish = () => submit(async () => {
  await post('/api/auth/two-step', { code: code.value })
  await enter()
})
</script>

<template>
  <form v-if="demo" class="space-y-5" novalidate @submit.prevent="tryIt">
    <h1 class="text-3xl font-semibold tracking-tight">Try it</h1>
    <p class="text-quiet">You come in as the owner of two made-up companies. Change anything you like: everybody shares them, and they are put back every night.</p>
    <p v-if="problem" role="alert" class="text-sm text-bad">{{ problem }}</p>
    <UButton type="submit" size="lg" class="w-full justify-center" :disabled="busy">{{ busy ? 'Opening…' : 'Open the demo' }}</UButton>
    <p class="text-sm text-quiet">Do not type anything private. No mail is sent, and files cannot be uploaded here.</p>
  </form>
  <form v-else-if="!needsCode" class="space-y-5" novalidate @submit.prevent="signIn">
    <h1 class="text-3xl font-semibold tracking-tight">Sign in</h1>
    <p v-if="stopped && !problem" role="alert" class="text-sm text-bad">{{ stopped }}</p>
    <p v-if="problem && !Object.keys(fields).length" role="alert" class="text-sm text-bad">{{ problem }}</p>
    <TextField v-model="email" label="Email" type="email" autocomplete="username" :error="fields.email" />
    <TextField v-model="password" label="Password" type="password" autocomplete="current-password" :error="fields.password" />
    <UButton type="submit" size="lg" class="w-full justify-center" :disabled="busy">{{ busy ? 'Signing in…' : 'Sign in' }}</UButton>
    <UButton v-if="passkeysWork()" type="button" size="lg" color="neutral" variant="outline" icon="i-lucide-fingerprint" class="w-full justify-center" :disabled="busy" @click="withPasskey">Use a passkey</UButton>
    <UButton v-if="theirs" :href="throughCompany(theirs.id, next)" external size="lg" color="neutral" variant="outline" icon="i-lucide-building" class="w-full justify-center">Sign in through {{ theirs.name }}</UButton>
    <p class="flex justify-between text-sm"><RouterLink to="/forgot-password" class="link">Forgot password</RouterLink><RouterLink to="/sign-up" class="link">Create an account</RouterLink></p>
  </form>
  <form v-else class="space-y-5" novalidate @submit.prevent="finish">
    <h1 class="text-3xl font-semibold tracking-tight">Enter your code</h1>
    <p v-if="problem && !fields.code" role="alert" class="text-sm text-bad">{{ problem }}</p>
    <TextField v-model="code" label="Code" autocomplete="one-time-code" help="From your authenticator app, or one of your recovery codes." :error="fields.code" />
    <UButton type="submit" size="lg" class="w-full justify-center" :disabled="busy">Continue</UButton>
  </form>
</template>
