<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { useForm } from '../../core/ui/form'

interface Choice { company: string; stopped: boolean }
const base = `/api/open/crm/stop/${encodeURIComponent(useRoute().params.code as string)}`
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['open', base], queryFn: () => get<Choice>(base), retry: false, refetchOnWindowFocus: false })
const form = useForm()
const stop = () => form.submit(async () => { client.setQueryData(['open', base], await post<Choice>(base)) })
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-md px-4 py-10 sm:py-16">
    <USkeleton v-if="!data && !error" class="h-40 w-full rounded-xl" aria-label="Loading" />
    <div v-else class="panel p-6">
      <template v-if="error"><h1 class="text-lg font-semibold">This address does not work</h1><p role="alert" class="mt-2 text-sm text-quiet">{{ error.message }}</p></template>
      <div v-else-if="data!.stopped" role="status"><h1 class="text-lg font-semibold">You get no more emails</h1><p class="mt-2 text-sm text-quiet">{{ data!.company }} can no longer email you from their customer list.</p></div>
      <template v-else>
        <h1 class="text-lg font-semibold">No more emails from {{ data!.company }}?</h1>
        <p class="mt-2 text-sm text-quiet">They will no longer be able to email you from their customer list.</p>
        <p v-if="form.problem.value" role="alert" class="mt-3 text-sm text-bad">{{ form.problem.value }}</p>
        <UButton class="mt-5" :loading="form.busy.value" @click="stop">Stop the emails</UButton>
      </template>
    </div>
  </main>
</template>
