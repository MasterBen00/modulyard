<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { useForm } from '../../core/ui/form'

interface View { company: string; email: string; wording: string; done: boolean }
const base = `/api/open/marketing/confirm/${encodeURIComponent(useRoute().params.token as string)}`
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['open', base], queryFn: () => get<View>(base), retry: false, refetchOnWindowFocus: false })
const form = useForm()
const confirm = () => form.submit(async () => { client.setQueryData(['open', base], await post<View>(base)) })
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-md px-4 py-10 sm:py-16">
    <USkeleton v-if="!data && !error" class="h-48 w-full rounded-xl" aria-label="Loading" />
    <div v-else class="panel p-6">
      <template v-if="error"><h1 class="text-lg font-semibold">This address does not work</h1><p role="alert" class="mt-2 text-sm text-quiet">{{ error.message }}</p></template>
      <div v-else-if="data!.done" role="status"><h1 class="text-lg font-semibold">Thank you, that is confirmed</h1><p class="mt-2 text-sm text-quiet">{{ data!.company }} may now email you at {{ data!.email }}. Every mail has a link to stop.</p></div>
      <template v-else>
        <h1 class="text-lg font-semibold">Is this right?</h1>
        <p class="mt-2 text-sm text-quiet">For {{ data!.email }}, to {{ data!.company }}:</p>
        <blockquote class="mt-3 border-l-2 border-edge pl-3 break-words whitespace-pre-wrap">{{ data!.wording }}</blockquote>
        <p v-if="form.problem.value" role="alert" class="mt-3 text-sm text-bad">{{ form.problem.value }}</p>
        <UButton class="mt-5" :loading="form.busy.value" @click="confirm">Yes, that is right</UButton>
        <p class="mt-4 text-sm text-quiet">Was it not you? Then close this page. Nothing will be sent.</p>
      </template>
    </div>
  </main>
</template>
