<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import type { OpenPlan } from './shared'

/** Everybody with the address can choose a plan here. It starts after they open the link in their email. */
const route = useRoute()
const base = `/api/open/subscribe/${encodeURIComponent(route.params.company as string)}`
const { data, error } = useQuery({ queryKey: ['open', base], queryFn: () => get<{ company: string; taxIncluded: boolean; plans: OpenPlan[] }>(base), retry: false, refetchOnWindowFocus: false })
const values = ref({ plan: null as string | null, people: '1', name: '', email: '', website: '' })
watch(data, (d) => {
  if (!d) return
  document.title = `Subscribe, ${d.company}`
  const wanted = d.plans.find((p) => p.id === route.query.plan) ?? (d.plans.length === 1 ? d.plans[0] : undefined)
  if (wanted) values.value.plan = wanted.id
}, { immediate: true })
const plan = computed(() => data.value?.plans.find((p) => p.id === values.value.plan))
const form = useForm()
const done = ref(false)
const send = () => form.submit(async () => { await post(base, { ...values.value, people: plan.value?.perPerson ? Number(values.value.people) || 0 : 1 }); done.value = true; scrollTo({ top: 0 }) })
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-xl px-4 py-8 sm:py-14">
    <div v-if="error" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This page is not available</h1><p class="mt-2 text-sm text-quiet">{{ error.message }}</p></div>
    <USkeleton v-else-if="!data" class="h-[32rem] w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header class="mb-6"><p class="text-sm text-quiet">{{ data.company }}</p><h1 class="text-2xl font-semibold tracking-tight">Choose your plan</h1></header>
      <div v-if="done" role="status" class="panel p-6"><UIcon name="i-lucide-mail" class="mb-3 size-7 text-brand" /><h2 class="text-lg font-semibold">Look in your mailbox</h2><p class="mt-2 break-words">We sent a link to {{ values.email }}. Your subscription starts when you confirm it there.</p></div>
      <p v-else-if="!data.plans.length" class="panel p-6">No plan is offered right now. Please come back later.</p>
      <form v-else class="relative space-y-6" novalidate @submit.prevent="send">
        <fieldset><legend class="sr-only">Plan</legend>
          <div class="space-y-3">
            <label v-for="p in data.plans" :key="p.id" class="panel flex cursor-pointer items-start gap-3 p-4 has-checked:border-brand"><input v-model="values.plan" type="radio" name="plan" :value="p.id" class="mt-1" />
              <span class="min-w-0 flex-1"><span class="block font-medium break-words">{{ p.name }}</span><span v-if="p.about" class="block text-sm break-words whitespace-pre-line text-quiet">{{ p.about }}</span>
                <span class="mt-1 block text-sm"><strong class="font-semibold">{{ p.price }}</strong> {{ p.perPerson ? 'a person, each' : 'each' }} {{ p.period }}<template v-if="p.usage">, plus {{ p.usage }} you use</template><template v-if="p.setup">. {{ p.setup }} once to start</template><template v-if="p.trial">. First {{ p.trial }} days free</template></span></span></label>
          </div>
          <p v-if="form.fields.value.plan" role="alert" class="mt-1.5 text-sm text-bad">{{ form.fields.value.plan }}</p>
          <p class="mt-2 text-sm text-quiet">{{ data.taxIncluded ? 'Prices include tax.' : 'Tax is added where it applies.' }} You can cancel at any time.</p>
        </fieldset>
        <div class="panel space-y-4 p-5">
          <TextField v-if="plan?.perPerson" v-model="values.people" label="How many people" inputmode="numeric" class="max-w-32" :error="form.fields.value.people" />
          <TextField v-model="values.name" label="Your name" required autocomplete="name" maxlength="200" :error="form.fields.value.name" />
          <TextField v-model="values.email" label="Email" type="email" required autocomplete="email" maxlength="254" :error="form.fields.value.email" />
          <!-- A trap for programs that fill in everything. People neither see it nor reach it. -->
          <div class="absolute -left-[9999px] h-px w-px overflow-hidden" aria-hidden="true"><input v-model="values.website" name="website" tabindex="-1" autocomplete="off" /></div>
          <p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
          <UButton type="submit" size="lg" :loading="form.busy.value">Go on</UButton>
        </div>
      </form>
    </template>
  </main>
</template>
