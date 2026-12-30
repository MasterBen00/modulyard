<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, onMounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatMoney } from '../../core/format'
import { useForm } from '../../core/ui/form'
import PaperPrint from './PaperPrint.vue'
import { EVERY, day } from './kit'
import { usePrint } from './print'

/** One gift: paying for it, and its receipt. */
interface Gift { company: string; details: string | null; currency: string; number: string; date: string; name: string | null; address: string | null; amount: string; state: string; kind: string; what: string | null; appeal: string | null; fund: string | null; inMemory: string | null; every: string | null; canPay: boolean; paying: boolean; asked: boolean; howToPay: string | null; trouble: string | null }
const route = useRoute()
const router = useRouter()
const company = route.params.company as string
const path = `/api/open/charity/${company}/gift/${route.params.key as string}`
const { data: g, error, refetch } = useQuery({ queryKey: ['open-gift', path], retry: false, refetchInterval: (q) => (q.state.data?.state === 'EXPECTED' ? 5_000 : false), queryFn: async () => { const x = await get<Gift>(path); document.title = `Your gift, ${x.company}`; return x } })
const form = useForm()
const pay = () => form.submit(async () => { location.assign((await post<{ address: string }>(`${path}/pay`)).address) })
onMounted(async () => {
  // Straight from the form to paying, once. Going back in the browser shows this page.
  if (route.query.pay) { await router.replace({ path: route.path }); await pay(); await refetch() }
})
const money = computed(() => (g.value ? formatMoney(g.value.amount, g.value.currency) : ''))
const lines = computed((): [string, string][] => { const x = g.value!; return ([['Day', day(x.date)], ['Gift', x.kind === 'GOODS' ? (x.what ?? 'Things') : money.value], ['For', x.appeal ?? x.fund ?? 'General purposes'], ['In memory of', x.inMemory ?? '']] as [string, string][]).filter(([, v]) => v) })
const { printing, print } = usePrint<'receipt'>()
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-xl space-y-5 px-4 py-8 text-sm sm:py-12">
    <div v-if="error && !g" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">We cannot find this gift</h1><p class="mt-2 text-quiet">Open the link in our mail again.</p></div>
    <USkeleton v-else-if="!g" class="h-80 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header><p class="text-quiet">{{ g.company }}, {{ g.number }}</p><h1 class="text-2xl font-semibold tracking-tight">{{ g.state === 'RECEIVED' ? g.name ? `Thank you, ${g.name}!` : 'Thank you!' : g.state === 'EXPECTED' ? 'One more step' : g.state === 'RETURNED' ? 'This gift was given back' : 'This gift did not come' }}</h1></header>
      <section class="panel space-y-4 p-5" aria-label="Your gift"><p class="text-3xl font-semibold tabular-nums">{{ g.kind === 'GOODS' ? g.what : money }}<span v-if="g.every" class="block text-base font-normal text-quiet">{{ EVERY[g.every] }}</span></p><dl class="space-y-1"><div v-for="[name, value] in lines.filter(([n]) => n !== 'Gift')" :key="name" class="flex justify-between gap-4"><dt class="text-quiet">{{ name }}</dt><dd class="text-right break-words">{{ value }}</dd></div></dl>
        <template v-if="g.state === 'RECEIVED'"><p v-if="g.every" class="rounded-md bg-success/10 p-3">Your regular gift has started. Our mail has a link to your own page, where you can change or stop it.</p><p v-if="!g.name">We sent your receipt by mail.</p><UButton v-else color="neutral" variant="outline" icon="i-lucide-printer" @click="print('receipt')">Print the receipt</UButton></template>
        <template v-else-if="g.state === 'EXPECTED'"><p v-if="g.asked || g.paying || route.query.paid === 'yes'" role="status">We are waiting for the payment. This takes a moment, and this page changes by itself.</p><p v-else-if="route.query.paid === 'no' || g.trouble" role="alert" class="rounded-md bg-warning/10 p-3">The payment did not go through. You can try again.</p>
          <p v-if="form.problem.value" role="alert" class="text-bad">{{ form.problem.value }}</p><UButton v-if="g.canPay" size="lg" :loading="form.busy.value" @click="pay">{{ g.paying ? 'Open the payment page again' : 'Pay now' }}</UButton>
          <div v-if="g.howToPay && !g.asked" class="border-t border-line pt-4"><h2 class="font-medium">{{ g.canPay ? 'Or pay with your bank' : 'How to pay' }}</h2><p class="mt-1 whitespace-pre-line">{{ g.howToPay }}</p><p class="mt-1">Please write <b>{{ g.number }}</b> with it.</p></div></template></section>
      <p><RouterLink :to="`/give/${company}`" class="link">See what else we collect for</RouterLink></p>
      <PaperPrint v-if="printing" :company="g.company" :details="g.details" title="Receipt" :under="g.number" :to="[g.name, g.address].filter(Boolean).join('\n')" :lines><p>We received this gift with thanks. Nothing was given in return.</p></PaperPrint>
    </template>
  </main>
</template>
