<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { useForm } from '../../core/ui/form'

/** Behind the link in every campaign text. Opening it changes nothing, as programs that check links do that too. */
interface View { company: string; phone: string; left: boolean; backWording: string }
const base = `/api/open/marketing/text/${encodeURIComponent(useRoute().params.token as string)}`
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['open', base], queryFn: () => get<View>(base), retry: false, refetchOnWindowFocus: false })
const form = useForm()
const send = (path: string) => form.submit(async () => { client.setQueryData(['open', base], await post<View>(base + path)) })
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-md px-4 py-10 sm:py-16">
    <USkeleton v-if="!data && !error" class="h-48 w-full rounded-xl" aria-label="Loading" />
    <div v-else-if="error" class="panel p-6"><h1 class="text-lg font-semibold">This address does not work</h1><p role="alert" class="mt-2 text-sm text-quiet">{{ error.message }}</p></div>
    <div v-else class="panel p-6">
      <template v-if="data!.left">
        <div role="status"><h1 class="text-lg font-semibold">You get no more of these texts</h1><p class="mt-2 text-sm text-quiet">{{ data!.company }} sends no more offers to {{ data!.phone }}. Texts about your orders or appointments can still come.</p></div>
        <p class="mt-5 border-t border-line pt-4 text-sm">Pressed it by mistake? With this button you say: "{{ data!.backWording }}"</p>
        <UButton class="mt-3" color="neutral" variant="outline" :loading="form.busy.value" @click="send('/back')">Get the texts again</UButton>
      </template>
      <template v-else>
        <h1 class="text-lg font-semibold">Texts from {{ data!.company }}</h1>
        <p class="mt-2 text-sm text-quiet">They go to {{ data!.phone }}. You can stop them now.</p>
        <UButton class="mt-5" :loading="form.busy.value" @click="send('')">Stop these texts</UButton>
      </template>
      <p v-if="form.problem.value" role="alert" class="mt-3 text-sm text-bad">{{ form.problem.value }}</p>
    </div>
  </main>
</template>
