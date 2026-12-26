<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'

/** Where a company outside asks to become a supplier. */
const base = `/api/open/suppliers/${encodeURIComponent(useRoute().params.company as string)}`
const { data, error } = useQuery({ queryKey: ['supplier-sign-up', base], queryFn: () => get<{ company: string; intro: string | null; papers: string[] }>(base), retry: false })
watch(data, (d) => { if (d) document.title = `Become a supplier, ${d.company}` }, { immediate: true })
const form = useForm()
const wish = ref({ name: '', person: '', email: '', phone: '', taxNumber: '', website: '', address: '', city: '', offers: '', extra: '' })
const sent = ref(false)
const send = () => form.submit(async () => { await post(base, wish.value); sent.value = true })
const general = computed(() => form.problem.value && !Object.keys(form.fields.value).length)
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-2xl space-y-6 px-4 py-8 sm:py-12">
    <div v-if="error" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This page is not open</h1><p class="mt-2 text-sm text-quiet">Check the address, or ask the company.</p></div>
    <USkeleton v-else-if="!data" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header>
        <p class="text-sm text-quiet">{{ data.company }}</p>
        <h1 class="text-2xl font-semibold tracking-tight">Become a supplier</h1>
        <p v-if="data.intro" class="mt-2 whitespace-pre-line break-words">{{ data.intro }}</p>
      </header>
      <section v-if="sent" class="panel p-5 sm:p-6" role="status"><h2 class="text-lg font-semibold">Thank you. We have your request.</h2><p class="mt-2">We look at it and write to {{ wish.email }}.</p></section>
      <form v-else class="panel space-y-4 p-5 sm:p-6" novalidate @submit.prevent="send">
        <TextField v-model="wish.name" label="Company" required maxlength="300" autocomplete="organization" :error="form.fields.value.name" />
        <FormField v-slot="x" label="What do you offer?" required :error="form.fields.value.offers"><textarea :id="x.id" v-model="wish.offers" class="input min-h-24" rows="4" maxlength="5000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
          <TextField v-model="wish.person" label="Your name" required maxlength="300" autocomplete="name" :error="form.fields.value.person" />
          <TextField v-model="wish.email" label="Email" type="email" required maxlength="300" autocomplete="email" :error="form.fields.value.email" />
          <TextField v-model="wish.phone" label="Phone" type="tel" maxlength="40" autocomplete="tel" :error="form.fields.value.phone" />
          <TextField v-model="wish.taxNumber" label="Tax number" maxlength="300" :error="form.fields.value.taxNumber" />
          <TextField v-model="wish.address" label="Address" maxlength="300" autocomplete="street-address" :error="form.fields.value.address" />
          <TextField v-model="wish.city" label="Town or city" maxlength="300" autocomplete="address-level2" :error="form.fields.value.city" />
        </div>
        <TextField v-model="wish.website" label="Website" maxlength="300" autocomplete="url" :error="form.fields.value.website" />
        <div class="hidden" aria-hidden="true"><input v-model="wish.extra" tabindex="-1" autocomplete="off" aria-label="Leave this empty" /></div>
        <div v-if="data.papers.length" class="rounded-lg bg-raised p-3 text-sm"><p class="font-medium">If we accept, you have to show:</p><ul class="mt-1 list-disc pl-5"><li v-for="p in data.papers" :key="p">{{ p }}</li></ul></div>
        <p v-if="general" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Send request</UButton>
      </form>
    </template>
  </main>
</template>
