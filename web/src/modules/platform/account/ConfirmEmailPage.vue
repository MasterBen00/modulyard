<script setup lang="ts">
import { ref } from 'vue'
import { post } from '../../../core/api'
import { loadSession } from '../../../core/session'
import { useForm } from '../../../core/ui/form'
import { takeToken } from './token'

// A button, because some email programs open links by themselves.
const token = takeToken()
const { busy, problem, submit } = useForm()
const done = ref(false)
const confirm = async () => {
  done.value = await submit(() => post('/api/auth/confirm-email', { token }))
  if (done.value) await loadSession()
}
</script>

<template>
  <div class="space-y-5">
    <h1 class="text-3xl font-semibold tracking-tight">{{ done ? 'Email confirmed' : 'Confirm your email' }}</h1>
    <p v-if="problem" role="alert" class="text-sm text-bad">{{ problem }}</p>
    <UButton size="lg" v-if="done" to="/" class="w-full justify-center">Continue</UButton>
    <UButton size="lg" v-else class="w-full justify-center" :disabled="busy" @click="confirm">Confirm email</UButton>
  </div>
</template>
