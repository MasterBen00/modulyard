<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { useForm } from '../../core/ui/form'

/** Behind the link in every campaign mail. Opening it changes nothing, as programs that check links do that too. */
interface View { company: string; email: string; left: boolean; topics: { id: string; name: string; about: string | null; on: boolean }[]; backWording: string }
const base = `/api/open/marketing/leave/${encodeURIComponent(useRoute().params.token as string)}`
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['open', base], queryFn: () => get<View>(base), retry: false, refetchOnWindowFocus: false })
const form = useForm()
const wanted = ref<string[]>([])
const saved = ref(false)
watch(data, (d) => { wanted.value = d?.topics.filter((t) => t.on).map((t) => t.id) ?? [] }, { immediate: true })
const send = async (path: string, body?: unknown) => { saved.value = false; return form.submit(async () => { client.setQueryData(['open', base], await post<View>(base + path, body)) }) }
const choose = async () => { saved.value = await send('/topics', { off: data.value!.topics.filter((t) => !wanted.value.includes(t.id)).map((t) => t.id) }) }
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-md px-4 py-10 sm:py-16">
    <USkeleton v-if="!data && !error" class="h-64 w-full rounded-xl" aria-label="Loading" />
    <div v-else-if="error" class="panel p-6"><h1 class="text-lg font-semibold">This address does not work</h1><p role="alert" class="mt-2 text-sm text-quiet">{{ error.message }}</p></div>
    <div v-else-if="data!.left" class="panel p-6">
      <div role="status"><h1 class="text-lg font-semibold">You get no more of these emails</h1><p class="mt-2 text-sm text-quiet">{{ data!.company }} sends no more campaign mail to {{ data!.email }}. Mail about your orders or questions can still come.</p></div>
      <p v-if="form.problem.value" role="alert" class="mt-3 text-sm text-bad">{{ form.problem.value }}</p>
      <p class="mt-5 border-t border-line pt-4 text-sm">Pressed it by mistake? With this button you say: "{{ data!.backWording }}"</p>
      <UButton class="mt-3" color="neutral" variant="outline" :loading="form.busy.value" @click="send('/back')">Get the emails again</UButton>
    </div>
    <div v-else class="space-y-6">
      <section class="panel p-6">
        <h1 class="text-lg font-semibold">Emails from {{ data!.company }}</h1>
        <p class="mt-2 text-sm text-quiet">They go to {{ data!.email }}. You can stop all of them now.</p>
        <p v-if="form.problem.value" role="alert" class="mt-3 text-sm text-bad">{{ form.problem.value }}</p>
        <UButton class="mt-5" :loading="form.busy.value" @click="send('')">Stop all emails</UButton>
      </section>
      <form v-if="data!.topics.length" class="panel p-6" @submit.prevent="choose">
        <fieldset class="space-y-3 text-sm"><legend class="mb-3 font-semibold">Or choose what you get</legend><label v-for="t in data!.topics" :key="t.id" class="flex cursor-pointer items-start gap-3"><input v-model="wanted" type="checkbox" :value="t.id" class="mt-0.5" /><span class="min-w-0 break-words"><span class="font-medium">{{ t.name }}</span><span v-if="t.about" class="block text-quiet">{{ t.about }}</span></span></label></fieldset>
        <UButton type="submit" class="mt-5" color="neutral" variant="outline" :disabled="form.busy.value">Save my choice</UButton>
        <p v-if="saved" role="status" class="mt-3 text-sm">Saved.</p>
      </form>
    </div>
  </main>
</template>
