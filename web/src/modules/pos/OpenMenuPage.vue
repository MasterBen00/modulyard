<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { useForm } from '../../core/ui/form'

/** The menu of one table, on the guest's own phone. */
interface Dish { id: string; name: string; about: string | null; contains: string | null; price: string; soldOut: boolean }
interface Menu { company: string; table: string; order: boolean; taxIncluded: boolean; parts: { name: string; about: string | null; dishes: Dish[] }[] }
interface Sent { id: string; text: string; state: string }
const base = `/api/open/menu/${encodeURIComponent(useRoute().params.key as string)}`
const { data, error } = useQuery({ queryKey: ['open', base], queryFn: () => get<Menu>(base), retry: false })
watch(data, (d) => { if (d) document.title = `Menu, ${d.company}` }, { immediate: true })

const chosen = reactive(new Map<string, { dish: Dish; quantity: number; note: string }>())
const pieces = computed(() => [...chosen.values()].reduce((sum, c) => sum + c.quantity, 0))
function change(dish: Dish, by: number) {
  const now = chosen.get(dish.id)
  const quantity = Math.min((now?.quantity ?? 0) + by, 50)
  if (quantity <= 0) chosen.delete(dish.id)
  else chosen.set(dish.id, { dish, quantity, note: now?.note ?? '' })
}

const sent = ref<Sent[]>([])
const states: Record<string, string> = { NEW: 'Waiting for our staff', TAKEN: 'We have it', REFUSED: 'Please talk to our staff' }
// The page asks only while somebody still waits.
useQuery({
  queryKey: ['open', base, 'asks'], enabled: computed(() => sent.value.some((s) => s.state === 'NEW')), refetchInterval: 5000,
  queryFn: async () => { for (const s of sent.value.filter((x) => x.state === 'NEW')) s.state = (await get<{ state: string }>(`${base}/asks/${s.id}`)).state; return Date.now() },
})
const form = useForm()
const looking = ref(false)
const note = ref('')
let key = crypto.randomUUID()
async function send(kind: 'ORDER' | 'HELP' | 'BILL', text: string) {
  const dishes = kind === 'ORDER' ? [...chosen.values()].map((c) => ({ item: c.dish.id, quantity: c.quantity, note: c.note || null })) : null
  const id = key
  if (!(await form.submit(() => post(`${base}/asks`, { id, kind, dishes, note: kind === 'ORDER' ? note.value || null : null })))) return
  key = crypto.randomUUID()
  sent.value.unshift({ id, text, state: 'NEW' })
  if (kind === 'ORDER') { chosen.clear(); note.value = ''; looking.value = false }
}
const order = () => send('ORDER', [...chosen.values()].map((c) => `${c.quantity} × ${c.dish.name}`).join(', '))
</script>

<template>
  <main class="mx-auto min-h-screen max-w-2xl px-4 pt-8 pb-32">
    <div v-if="error" role="alert" class="py-20 text-center text-quiet"><h1>This menu is not here.</h1><p>Please ask our staff.</p></div>
    <USkeleton v-else-if="!data" class="h-64 rounded-xl" aria-label="Loading the menu" />
    <template v-else>
      <header><p class="text-sm text-quiet">{{ data.table }}</p><h1 class="text-2xl font-semibold break-words">{{ data.company }}</h1></header>
      <div v-if="data.order" class="mt-4 flex flex-wrap gap-2"><UButton color="neutral" variant="outline" size="lg" icon="i-lucide-hand" :disabled="form.busy.value" @click="send('HELP', 'Somebody comes to your table')">Call our staff</UButton><UButton color="neutral" variant="outline" size="lg" icon="i-lucide-receipt" :disabled="form.busy.value" @click="send('BILL', 'The bill')">Ask for the bill</UButton></div>
      <p v-if="form.problem.value && !looking" role="alert" class="mt-3 text-sm text-bad">{{ form.problem.value }}</p>
      <section v-if="sent.length" class="panel mt-4 p-4 text-sm" aria-label="What you asked for" aria-live="polite">
        <h2 class="font-semibold">What you asked for</h2>
        <ul class="mt-1 divide-y divide-line"><li v-for="s in sent" :key="s.id" class="flex flex-wrap justify-between gap-x-4 py-2"><span class="min-w-0 break-words">{{ s.text }}</span><span :class="s.state === 'TAKEN' ? 'text-success' : s.state === 'REFUSED' ? 'text-bad' : 'text-quiet'">{{ states[s.state] }}</span></li></ul>
      </section>
      <p v-if="!data.parts.length" class="py-16 text-center text-quiet">The menu is empty at the moment.</p>
      <section v-for="p in data.parts" :key="p.name" class="mt-8" :aria-label="p.name">
        <h2 class="text-lg font-semibold">{{ p.name }}</h2><p v-if="p.about" class="text-sm whitespace-pre-line text-quiet">{{ p.about }}</p>
        <ul class="panel mt-2 divide-y divide-line">
          <li v-for="d in p.dishes" :key="d.id" class="flex items-start justify-between gap-4 p-4">
            <div class="min-w-0"><p class="font-medium break-words" :class="d.soldOut && 'text-quiet line-through'">{{ d.name }}</p><p v-if="d.about" class="text-sm break-words text-quiet">{{ d.about }}</p><p v-if="d.contains" class="text-sm break-words text-quiet">Contains: {{ d.contains }}</p><p class="mt-1 text-sm tabular-nums">{{ d.price }}</p></div>
            <span v-if="d.soldOut" class="shrink-0 text-sm text-quiet">Sold out</span>
            <div v-else-if="data.order" class="flex shrink-0 items-center gap-2">
              <template v-if="chosen.get(d.id)"><UButton color="neutral" variant="outline" class="size-11 justify-center" icon="i-lucide-minus" :aria-label="`One less ${d.name}`" @click="change(d, -1)" /><span class="w-6 text-center tabular-nums">{{ chosen.get(d.id)!.quantity }}</span></template>
              <UButton color="neutral" variant="outline" class="size-11 justify-center" icon="i-lucide-plus" :aria-label="`Add ${d.name}`" @click="change(d, 1)" />
            </div>
          </li>
        </ul>
      </section>
      <p v-if="!data.taxIncluded" class="mt-4 text-sm text-quiet">Tax is added to these prices.</p>
      <p class="mt-4 text-sm text-quiet">Tell our staff about any allergy before you eat.</p>
      <div v-if="pieces" class="fixed inset-x-0 bottom-0 border-t border-line bg-panel p-4"><div class="mx-auto max-w-2xl"><UButton block size="xl" @click="looking = true">Look at your order, {{ pieces }}</UButton></div></div>
      <ModalDialog v-if="looking" title="Your order" @close="looking = false">
        <form class="space-y-4" novalidate @submit.prevent="order">
          <ul class="space-y-3"><li v-for="c in chosen.values()" :key="c.dish.id" class="text-sm"><p class="flex justify-between gap-4"><span class="font-medium">{{ c.quantity }} × {{ c.dish.name }}</span><span class="shrink-0 tabular-nums">{{ c.dish.price }}{{ c.quantity > 1 ? ' each' : '' }}</span></p><input v-model="c.note" class="input mt-1" maxlength="200" :aria-label="`Wish for ${c.dish.name}`" placeholder="A wish, such as no onions" /></li></ul>
          <FormField v-slot="x" label="Anything else?"><input :id="x.id" v-model="note" class="input" maxlength="300" /></FormField>
          <p class="text-sm text-quiet">Our staff check it first. You pay at the end.</p>
          <p v-if="form.problem.value" role="alert" class="text-sm text-bad">{{ form.problem.value }}</p>
          <UButton type="submit" size="lg" :loading="form.busy.value" :disabled="!pieces">Send the order</UButton>
        </form>
      </ModalDialog>
    </template>
  </main>
</template>
