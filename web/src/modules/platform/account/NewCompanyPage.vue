<script setup lang="ts">
import { useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { useRouter } from 'vue-router'
import { post } from '../../../core/api'
import { loadSession } from '../../../core/session'
import { useForm } from '../../../core/ui/form'
import PageHeader from '../../../core/ui/PageHeader.vue'
import CompanyFields from './CompanyFields.vue'
import { localTimeZone, useCountry } from './places'

const router = useRouter()
const client = useQueryClient()
const { busy, problem, fields, submit } = useForm()
const { countryCode, currencyCode, both } = useCountry()
const companyName = ref('')
const create = () => submit(async () => {
  await post('/api/companies', { companyName: companyName.value, ...both.value, timeZone: localTimeZone })
  client.clear()
  await loadSession()
  await router.push('/setup')
})
</script>

<template>
  <PageHeader title="New company" />
  <form class="panel max-w-xl space-y-4 p-5" novalidate @submit.prevent="create">
    <p v-if="problem" role="alert" class="text-sm text-bad">{{ problem }}</p>
    <CompanyFields v-model:name="companyName" v-model:country="countryCode" v-model:currency="currencyCode" :errors="fields" />
    <UButton type="submit"  :disabled="busy">Create company</UButton>
  </form>
</template>
