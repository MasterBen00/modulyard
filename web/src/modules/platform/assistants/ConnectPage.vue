<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import { post } from '../../../core/api'
import { me } from '../../../core/session'
import PageHeader from '../../../core/ui/PageHeader.vue'
import { useForm } from '../../../core/ui/form'

/** An assistant opens this page in the browser to ask whether it may come in. */
const route = useRoute()
const asked = computed(() => Object.fromEntries(['client_id', 'redirect_uri', 'response_type', 'code_challenge', 'code_challenge_method', 'resource', 'state'].map((name) => [name, typeof route.query[name] === 'string' ? route.query[name] : null])))
const { data, error } = useQuery({ queryKey: ['assistant', asked], queryFn: () => post<{ name: string; place: string; company: string; refused: string }>('/api/assistants/question', asked.value), retry: false, gcTime: 0 })
const { busy, problem, submit } = useForm()
const leave = (to: string) => window.location.assign(to)
const allow = () => submit(async () => leave((await post<{ to: string }>('/api/assistants/allow', asked.value)).to))
</script>

<template>
  <PageHeader title="Connect an assistant" />
  <p v-if="error" role="alert" class="max-w-xl text-bad">{{ error.message }}</p>
  <section v-else-if="data" class="panel max-w-xl space-y-4 p-5 text-sm">
    <p class="text-base"><strong class="font-semibold">{{ data.name }}</strong> wants to use {{ data.company }} as you, {{ me?.name }}.</p>
    <p>The access goes to <strong class="font-semibold break-all">{{ data.place }}</strong>. Say no when you did not just ask for this there.</p>
    <ul class="list-disc space-y-1 pl-5">
      <li>It can read what you may see, without wages and other private details. What it reads leaves this app and goes to the company behind the assistant.</li>
      <li>It cannot change, send or pay anything. What it wants to change waits for your yes here.</li>
      <li>You can disconnect it at any time under Your assistants.</li>
    </ul>
    <p v-if="problem" role="alert" class="text-bad">{{ problem }}</p>
    <div class="flex gap-2"><UButton icon="i-lucide-check" :disabled="busy" @click="allow">Allow</UButton><UButton color="neutral" variant="outline" :disabled="busy" @click="leave(data.refused)">No</UButton></div>
  </section>
</template>
