<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { useForm } from '../../core/ui/form'
import type { OpenPlan } from './shared'

/** Needs a press, as programs that check mail open every link by themselves. */
const router = useRouter()
const base = `/api/open/subscribe/confirm/${encodeURIComponent(useRoute().params.token as string)}`
const { data, error } = useQuery({ queryKey: ['open', base], queryFn: () => get<{ company: string; name: string; people: number; plan: OpenPlan; taxIncluded: boolean; started: boolean }>(base), retry: false, refetchOnWindowFocus: false })
watch(data, (d) => { if (d) document.title = `${d.plan.name}, ${d.company}` }, { immediate: true })
const form = useForm()
const start = () => form.submit(async () => { await router.replace((await post<{ address: string }>(base)).address) })
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-lg px-4 py-8 sm:py-14">
    <div v-if="error" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This link does not work any more</h1><p class="mt-2 text-sm text-quiet">It may be older than 2 days. Choose your plan again to get a new one.</p></div>
    <USkeleton v-else-if="!data" class="h-56 w-full rounded-xl" aria-label="Loading" />
    <div v-else class="panel space-y-4 p-6">
      <div><p class="text-sm text-quiet">{{ data.company }}</p><h1 class="text-xl font-semibold tracking-tight break-words">{{ data.plan.name }}</h1></div>
      <p class="break-words">Hello {{ data.name }}. You pay <strong class="font-semibold">{{ data.plan.price }}</strong> {{ data.plan.perPerson ? `a person for ${data.people}, each` : 'each' }} {{ data.plan.period }}<template v-if="data.plan.usage">, plus {{ data.plan.usage }} you use</template><template v-if="!data.taxIncluded">, and tax where it applies</template>.<template v-if="data.plan.setup"> {{ data.plan.setup }} is paid once.</template><template v-if="data.plan.trial"> The first {{ data.plan.trial }} days are free.</template> It goes on until you cancel, which you can do yourself at any time.</p>
      <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
      <UButton size="lg" :loading="form.busy.value" @click="start">{{ data.started ? 'Open my subscription' : data.plan.trial ? 'Start the free trial' : 'Start and get the invoice' }}</UButton>
    </div>
  </main>
</template>
