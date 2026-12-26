<script setup lang="ts">
import { ref } from 'vue'
import { post } from '../../../core/api'
import TextField from '../../../core/ui/TextField.vue'
import { useForm } from '../../../core/ui/form'

const { busy, problem, fields, submit } = useForm()
const email = ref('')
const sent = ref(false)
const ask = async () => { sent.value = await submit(() => post('/api/auth/forgot-password', { email: email.value })) }
</script>

<template>
  <div v-if="sent" class="space-y-3" role="status">
    <h1 class="text-3xl font-semibold tracking-tight">Check your email</h1>
    <p class="text-sm">If {{ email }} has an account, a link is on its way. It works for one hour.</p>
    <RouterLink to="/sign-in" class="link text-sm">Back to sign in</RouterLink>
  </div>
  <form v-else class="space-y-5" novalidate @submit.prevent="ask">
    <h1 class="text-3xl font-semibold tracking-tight">Forgot password</h1>
    <p v-if="problem && !fields.email" role="alert" class="text-sm text-bad">{{ problem }}</p>
    <TextField v-model="email" label="Email" type="email" autocomplete="username" :error="fields.email" />
    <UButton type="submit" size="lg" class="w-full justify-center" :disabled="busy">Send a link</UButton>
  </form>
</template>
