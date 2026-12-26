<script setup lang="ts">
import FormField from '../../../core/ui/FormField.vue'
import TextField from '../../../core/ui/TextField.vue'
import { countries, currencies } from './places'

defineProps<{ errors: Record<string, string> }>()
const name = defineModel<string>('name', { required: true })
const country = defineModel<string>('country', { required: true })
const currency = defineModel<string>('currency', { required: true })
</script>

<template>
  <TextField v-model="name" label="Company name" required maxlength="160" autocomplete="organization" :error="errors.companyName" />
  <div class="grid gap-4 sm:grid-cols-2">
    <FormField v-slot="f" label="Country" :error="errors.countryCode"><select :id="f.id" v-model="country" class="input"><option v-for="c in countries" :key="c.code" :value="c.code">{{ c.name }}</option></select></FormField>
    <FormField v-slot="f" label="Main currency" :error="errors.currencyCode"><select :id="f.id" v-model="currency" class="input"><option v-for="c in currencies" :key="c.code" :value="c.code">{{ c.name }}</option></select></FormField>
  </div>
</template>
