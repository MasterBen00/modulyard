<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'

/** What people outside the company fill in. */
const base = `/api/open/crm/form/${encodeURIComponent(useRoute().params.code as string)}`
const { data, error } = useQuery({ queryKey: ['open', base], queryFn: () => get<{ company: string; title: string; intro: string | null }>(base), retry: false, refetchOnWindowFocus: false })
watch(data, (d) => { if (d) document.title = `${d.title}, ${d.company}` }, { immediate: true })
const form = useForm()
const values = ref({ name: '', organisation: '', email: '', phone: '', city: '', message: '', website: '' })
const thanks = ref('')
const send = () => form.submit(async () => { thanks.value = (await post<{ text: string }>(base, values.value)).text })
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-lg px-4 py-8 sm:py-14">
    <div v-if="error" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This form is not available</h1><p class="mt-2 text-sm text-quiet">{{ error.message }}</p></div>
    <USkeleton v-else-if="!data" class="h-[32rem] w-full rounded-xl" aria-label="Loading" />
    <div v-else-if="thanks" role="status" class="panel p-6"><UIcon name="i-lucide-circle-check" class="mb-3 size-7 text-success" /><p class="whitespace-pre-wrap break-words">{{ thanks }}</p></div>
    <template v-else>
      <header class="mb-6"><p class="text-sm text-quiet">{{ data.company }}</p><h1 class="text-2xl font-semibold tracking-tight break-words">{{ data.title }}</h1><p v-if="data.intro" class="mt-2 text-sm whitespace-pre-wrap break-words text-quiet">{{ data.intro }}</p></header>
      <form class="panel space-y-4 p-5 sm:p-6" novalidate @submit.prevent="send">
        <TextField v-model="values.name" label="Your name" required autocomplete="name" maxlength="200" :error="form.fields.value.name" />
        <TextField v-model="values.organisation" label="Organisation" autocomplete="organization" maxlength="200" />
        <TextField v-model="values.email" label="Email" type="email" autocomplete="email" maxlength="254" help="We need your email or phone number, so we can answer." :error="form.fields.value.email" />
        <TextField v-model="values.phone" label="Phone" type="tel" autocomplete="tel" maxlength="40" :error="form.fields.value.phone" />
        <TextField v-model="values.city" label="Town or city" autocomplete="address-level2" maxlength="100" />
        <FormField v-slot="x" label="What can we do for you?" :error="form.fields.value.message"><textarea :id="x.id" v-model="values.message" class="input min-h-28" maxlength="5000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <!-- A trap for programs that fill in everything. People neither see it nor reach it. -->
        <div class="absolute -left-[9999px] h-px w-px overflow-hidden" aria-hidden="true"><input v-model="values.website" name="website" tabindex="-1" autocomplete="off" /></div>
        <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Send</UButton>
      </form>
    </template>
  </main>
</template>
