<script setup lang="ts">
import { reactive } from 'vue'
import { useRouter } from 'vue-router'
import { post } from '../../../core/api'
import { loadSession } from '../../../core/session'
import TextField from '../../../core/ui/TextField.vue'
import { useForm } from '../../../core/ui/form'
import CompanyFields from './CompanyFields.vue'
import { localTimeZone, useCountry } from './places'

const router = useRouter()
const { busy, problem, fields, submit } = useForm()
const { countryCode, currencyCode, both } = useCountry()
const form = reactive({ name: '', email: '', password: '', companyName: '' })
const signUp = () => submit(async () => {
  await post('/api/auth/sign-up', { ...form, ...both.value, timeZone: localTimeZone })
  await loadSession()
  await router.push('/setup')
})
</script>

<template>
  <form class="space-y-5" novalidate @submit.prevent="signUp">
    <h1 class="text-3xl font-semibold tracking-tight">Create an account</h1>
    <p v-if="problem" role="alert" class="text-sm text-bad">{{ problem }}</p>
    <TextField v-model="form.name" label="Your name" autocomplete="name" :error="fields.name" />
    <TextField v-model="form.email" label="Email" type="email" autocomplete="username" :error="fields.email" />
    <TextField v-model="form.password" label="Password" type="password" autocomplete="new-password" help="At least 10 characters." :error="fields.password" />
    <CompanyFields v-model:name="form.companyName" v-model:country="countryCode" v-model:currency="currencyCode" :errors="fields" />
    <UButton type="submit" size="lg" class="w-full justify-center" :disabled="busy">{{ busy ? 'Creating…' : 'Create account' }}</UButton>
    <p class="text-sm">Already have one? <RouterLink to="/sign-in" class="link">Sign in</RouterLink></p>
  </form>
</template>
