<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get, post } from '../../core/api'
import { formatNumber } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import type { Scanned } from './scan'

/** The walk itself: place after place, with how many go into which basket. */
interface Step { location: string; place: string; item: string; name: string; code: string | null; lot: string | null; lotNumber: string | null; unit: string; quantity: string; got: string | null; parts: { basket: number; quantity: string; got: string | null }[] }
interface One { id: string; number: string; state: string; warehouse: string; zone: string | null; baskets: { number: number; delivery: string; order: string | null; contact: string | null }[]; steps: Step[] }
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const path = computed(() => `/api/inventory/rounds/${route.params.id}`)
const { data, error } = useQuery({ queryKey: computed(() => ['inventory', 'round', route.params.id]), queryFn: () => get<One>(path.value) })
const key = (s: Step) => [s.location, s.item, s.lot].join(' ')
const amounts = reactive<Record<string, string>>({})
watch(data, (d) => d?.steps.forEach((s) => { amounts[key(s)] = String(Number(s.got ?? s.quantity)) }), { immediate: true })
const done = computed(() => data.value?.steps.filter((s) => s.got !== null).length ?? 0)
const next = computed(() => data.value?.steps.find((s) => s.got === null))
const found = ref<string | null>(null)
const code = ref('')
const said = ref('')
const form = useForm()
async function take(s: Step, quantity: string | null) {
  const ok = await form.submit(async () => { client.setQueryData(['inventory', 'round', route.params.id], await post<One>(`${path.value}/got`, { location: s.location, item: s.item, lot: s.lot, quantity })) })
  if (ok) { found.value = null; said.value = '' }
}
async function scan() {
  const text = code.value.trim()
  code.value = ''
  if (!text) return
  const open = data.value!.steps.filter((s) => s.got === null)
  try {
    const s = await get<Scanned>(`/api/inventory/scan?code=${encodeURIComponent(text)}`)
    const hit = open.find((o) => (s.kind === 'PLACE' ? o.location === s.location : o.item === s.item && (!s.lot || o.lotNumber?.toLowerCase() === s.lot.toLowerCase())))
    found.value = hit ? key(hit) : null
    said.value = hit ? `Right: ${hit.name}, take ${formatNumber(hit.quantity)} ${hit.unit}` : `${s.itemName ?? s.locationName}${s.lot ? ` ${s.lot}` : ''} is not needed any more in this round.`
    navigator.vibrate?.(hit ? 40 : [80, 60, 80])
  } catch (e) {
    said.value = (e as Error).message
  }
}
async function finish() {
  let ended = { ready: 0, missing: 0, skipped: 0 }
  if (!(await form.submit(async () => { ended = await post(`${path.value}/finish`) }))) return
  await client.invalidateQueries()
  toast(ended.missing ? `Round finished. In ${ended.missing} of the deliveries something is missing.` : 'Round finished', !!ended.missing)
}
const asking = ref(false)
async function cancel() {
  if (!asking.value) { asking.value = true; return }
  if (!(await form.submit(() => post(`${path.value}/cancel`)))) return
  await client.invalidateQueries({ queryKey: ['inventory'] })
  await router.push('/inventory/rounds')
}
</script>

<template>
  <div class="mx-auto max-w-2xl">
    <PageHeader :title="data?.number ?? 'Picking round'" :note="data ? [data.warehouse, data.zone].filter(Boolean).join(', ') : undefined" :back="{ to: '/inventory/rounds', title: 'Picking rounds' }" />
    <p v-if="error" role="alert" class="text-bad">{{ error.message }}</p>
    <USkeleton v-else-if="!data" class="h-64 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <section class="panel p-4 text-sm" aria-label="Baskets">
        <ul class="grid gap-2 sm:grid-cols-2"><li v-for="b in data.baskets" :key="b.number" class="flex items-center gap-3"><span class="flex size-8 shrink-0 items-center justify-center rounded-lg bg-brand font-semibold text-white dark:text-black">{{ b.number }}</span><RouterLink :to="`/r/inventory.delivery/${b.delivery}`" class="min-w-0 break-words hover:text-brand hover:underline">{{ [b.contact, b.order].filter(Boolean).join(', ') }}</RouterLink></li></ul>
      </section>
      <p v-if="data.state !== 'OPEN'" class="panel mt-4 p-4 text-sm">{{ data.state === 'DONE' ? 'This round is finished. Pack the baskets, then deliver each delivery.' : 'This round was cancelled.' }}</p>
      <form v-else class="panel mt-4 space-y-3 p-4" @submit.prevent="scan">
        <FormField v-slot="x" label="Scan a shelf or an item"><input :id="x.id" v-model="code" class="input" autocomplete="off" autocapitalize="off" enterkeyhint="done" /></FormField>
        <p v-if="said" aria-live="polite" class="font-medium" :class="!found && 'text-bad'">{{ said }}</p>
        <p class="text-sm text-quiet">{{ done }} of {{ data.steps.length }} fetched</p>
      </form>
      <ul class="panel mt-4 divide-y divide-line" aria-label="Goods">
        <li v-for="s in data.steps" :key="key(s)" class="p-4" :class="[data.state === 'OPEN' && s.got === null && (found ? found === key(s) : next === s) && 'bg-raised']" :aria-label="s.name">
          <div class="flex items-start justify-between gap-3">
            <div class="min-w-0"><p class="text-sm font-semibold text-brand">{{ s.place }}</p><p class="font-medium break-words">{{ s.name }}</p><p v-if="s.lotNumber || s.code" class="text-sm break-words text-quiet">{{ [s.code, s.lotNumber].filter(Boolean).join(', ') }}</p></div>
            <p class="shrink-0 text-right tabular-nums"><span class="text-lg font-semibold">{{ formatNumber(s.quantity) }}</span> {{ s.unit }}<span v-if="s.got !== null" class="block text-sm" :class="Number(s.got) < Number(s.quantity) ? 'text-bad' : 'text-success'">{{ Number(s.got) < Number(s.quantity) ? `Only ${formatNumber(s.got)}` : 'Fetched' }}</span></p>
          </div>
          <ul class="mt-2 flex flex-wrap gap-2 text-sm"><li v-for="p in s.parts" :key="p.basket" class="rounded-lg border border-line px-2 py-1 tabular-nums">Basket <strong>{{ p.basket }}</strong>: {{ formatNumber(p.got ?? p.quantity) }}</li></ul>
          <div v-if="data.state === 'OPEN'" class="mt-3 flex items-center gap-2">
            <template v-if="s.got === null"><input v-model="amounts[key(s)]" class="input w-24 text-right tabular-nums" inputmode="decimal" :aria-label="`Taken: ${s.name}`" /><UButton :loading="form.busy.value" @click="take(s, amounts[key(s)]!.replaceAll(',', ''))">Got it</UButton></template>
            <button v-else type="button" class="link text-sm" @click="take(s, null)">Change</button>
          </div>
        </li>
      </ul>
      <p v-if="form.problem.value" role="alert" class="mt-4 text-sm text-bad">{{ form.problem.value }}</p>
      <div v-if="data.state === 'OPEN'" class="mt-4 flex flex-wrap gap-2">
        <UButton :disabled="done < data.steps.length" :loading="form.busy.value" @click="finish">Finish the round</UButton>
        <UButton color="neutral" variant="outline" @click="cancel">{{ asking ? 'Yes, cancel it' : 'Cancel the round' }}</UButton>
      </div>
    </template>
  </div>
</template>
