<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { post } from '../../../core/api'
import { loadSession, me } from '../../../core/session'
import TextField from '../../../core/ui/TextField.vue'
import { useForm } from '../../../core/ui/form'
import { takeToken } from './token'

const router = useRouter()
// Kept for this tab only, so signing in first does not lose the invitation.
const token = takeToken() || sessionStorage.getItem('invitation') || ''
sessionStorage.setItem('invitation', token)
const { busy, problem, fields, submit } = useForm()
const invitation = ref<{ company: string; email: string; hasAccount: boolean } | null>(null)
const name = ref('')
const password = ref('')
onMounted(() => submit(async () => (invitation.value = await post('/api/auth/invitation', { token }))))
const accept = () => submit(async () => {
  await post('/api/auth/invitation/accept', { token, name: name.value, password: password.value })
  sessionStorage.removeItem('invitation')
  await loadSession()
  await router.push('/')
})
</script>

<template>
  <form class="space-y-5" novalidate @submit.prevent="accept">
    <h1 class="text-3xl font-semibold tracking-tight">{{ invitation ? `Join ${invitation.company}` : 'Invitation' }}</h1>
    <p v-if="problem" role="alert" class="text-sm text-bad">{{ problem }}</p>
    <template v-if="invitation?.hasAccount && me?.email !== invitation.email">
      <p class="text-sm">Sign in as {{ invitation.email }} to accept.</p>
      <UButton size="lg" to="/sign-in?next=/invitation" class="w-full justify-center">Sign in</UButton>
    </template>
    <template v-else-if="invitation">
      <template v-if="!invitation.hasAccount">
        <p class="text-sm">Your account will use {{ invitation.email }}.</p>
        <TextField v-model="name" label="Your name" autocomplete="name" :error="fields.name" />
        <TextField v-model="password" label="Password" type="password" autocomplete="new-password" help="At least 10 characters." :error="fields.password" />
      </template>
      <UButton type="submit" size="lg" class="w-full justify-center" :disabled="busy">Join</UButton>
    </template>
  </form>
</template>
