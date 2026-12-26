<script setup lang="ts">
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { post } from '../../../core/api'
import { me } from '../../../core/session'
import TextField from '../../../core/ui/TextField.vue'
import { useForm } from '../../../core/ui/form'
import { toast } from '../../../core/ui/toast'
import { takeToken } from './token'

const token = takeToken()
const router = useRouter()
const { busy, problem, fields, submit } = useForm()
const password = ref('')
async function save() {
  if (!(await submit(() => post('/api/auth/reset-password', { token, password: password.value })))) return
  me.value = null
  toast('Password changed. Sign in with the new one.')
  await router.push('/sign-in')
}
</script>

<template>
  <form class="space-y-5" novalidate @submit.prevent="save">
    <h1 class="text-3xl font-semibold tracking-tight">Choose a new password</h1>
    <p v-if="problem && !fields.password" role="alert" class="text-sm text-bad">{{ problem }} <RouterLink to="/forgot-password" class="link">Ask for a new link</RouterLink></p>
    <TextField v-model="password" label="New password" type="password" autocomplete="new-password" help="At least 10 characters." :error="fields.password" />
    <UButton type="submit" size="lg" class="w-full justify-center" :disabled="busy">Save password</UButton>
  </form>
</template>
