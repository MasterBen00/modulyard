<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import type { Block } from './blocks'
import BlocksView from './BlocksView.vue'

/** A page anybody can open and fill in. */
interface Page { company: string; brand: string; title: string; blocks: Block[]; pictures: string; askPhone: boolean; askOrganisation: boolean; askMessage: boolean; wording: string | null; button: string }
const route = useRoute()
const base = `/api/open/marketing/form/${encodeURIComponent(route.params.code as string)}`
const { data, error } = useQuery({ queryKey: ['open', base], queryFn: () => get<Page>(base), retry: false, refetchOnWindowFocus: false })
watch(data, (d) => { if (d) document.title = `${d.title}, ${d.company}` }, { immediate: true })
const form = useForm()
const values = ref({ name: '', email: '', phone: '', organisation: '', message: '', agreed: false, website: '' })
const done = ref<{ text: string; confirm: boolean }>()
const send = () => form.submit(async () => { done.value = await post(base, { ...values.value, from: typeof route.query.from === 'string' ? route.query.from : null }) })
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-lg px-4 py-8 sm:py-14">
    <div v-if="error" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This page is not available</h1><p class="mt-2 text-sm text-quiet">{{ error.message }}</p></div>
    <USkeleton v-else-if="!data" class="h-[32rem] w-full rounded-xl" aria-label="Loading" />
    <div v-else-if="done" role="status" class="panel p-6"><UIcon name="i-lucide-circle-check" class="mb-3 size-7 text-success" /><p class="whitespace-pre-wrap break-words">{{ done.text }}</p><p v-if="done.confirm" class="mt-3 break-words">One more step for our emails: open the mail we just sent to {{ values.email }} and press the button on the page behind it. No mail means this address is already confirmed.</p></div>
    <template v-else>
      <header class="mb-6 border-l-4 pl-4" :style="{ borderColor: data.brand }"><p class="text-sm text-quiet">{{ data.company }}</p><h1 class="text-2xl font-semibold tracking-tight break-words">{{ data.title }}</h1></header>
      <BlocksView v-if="data.blocks.length" class="mb-6" :blocks="data.blocks" :pictures="data.pictures" />
      <form class="panel relative space-y-4 p-5 sm:p-6" novalidate @submit.prevent="send">
        <TextField v-model="values.name" label="Your name" required autocomplete="name" maxlength="200" :error="form.fields.value.name" />
        <TextField v-model="values.email" label="Email" type="email" required autocomplete="email" maxlength="254" :error="form.fields.value.email" />
        <TextField v-if="data.askPhone" v-model="values.phone" label="Phone" type="tel" autocomplete="tel" maxlength="40" :error="form.fields.value.phone" />
        <TextField v-if="data.askOrganisation" v-model="values.organisation" label="Organisation" autocomplete="organization" maxlength="200" :error="form.fields.value.organisation" />
        <FormField v-if="data.askMessage" v-slot="x" label="Message" :error="form.fields.value.message"><textarea :id="x.id" v-model="values.message" class="input min-h-28" maxlength="5000" :aria-invalid="x.invalid" :aria-describedby="x.describedby" /></FormField>
        <label v-if="data.wording" class="flex cursor-pointer items-start gap-3 text-sm"><input v-model="values.agreed" type="checkbox" class="mt-0.5" /><span class="min-w-0 break-words whitespace-pre-wrap">{{ data.wording }}</span></label>
        <!-- A trap for programs that fill in everything. People neither see it nor reach it. -->
        <div class="absolute -left-[9999px] h-px w-px overflow-hidden" aria-hidden="true"><input v-model="values.website" name="website" tabindex="-1" autocomplete="off" /></div>
        <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">{{ data.button }}</UButton>
      </form>
    </template>
  </main>
</template>
