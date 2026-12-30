<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { get, put } from '../../core/api'
import FormField from '../../core/ui/FormField.vue'
import { attempt } from '../../core/ui/toast'

interface Setup {
  ready: boolean; problem: string | null; readers: { id: string; name: string; online: boolean }[]
  tills: { id: string; name: string; reader: string | null; readerName: string | null }[]; methods: { id: string; name: string; onReader: boolean }[]
}
const client = useQueryClient()
const { data, error } = useQuery({ queryKey: ['pos-readers'], queryFn: () => get<Setup>('/api/pos/settings/readers') })
async function choose(till: string, before: string | null, list: HTMLSelectElement) {
  const reader = list.value || null
  // Refused, for example because another till has it: the list shows again what is true.
  if (!(await attempt(() => put(`/api/pos/settings/readers/${till}`, { reader }), 'Saved'))) list.value = before ?? ''
  await client.invalidateQueries({ queryKey: ['pos-readers'] })
}
</script>

<template>
  <section class="panel p-5 text-sm">
    <h2 class="font-semibold">Card readers</h2>
    <p v-if="error" role="alert" class="mt-2 text-bad">{{ error.message }}</p>
    <USkeleton v-else-if="!data" class="mt-2 h-16" aria-label="Loading" />
    <p v-else-if="!data.ready" class="mt-1 text-quiet">The till can send the amount to a card reader. <RouterLink to="/settings/connections" class="link">Connect Stripe Terminal</RouterLink> first. Any other card machine works too: type the amount on it yourself.</p>
    <div v-else class="mt-1 space-y-4">
      <p class="text-quiet">Choose the reader that stands beside each till.</p>
      <p v-if="data.problem" role="alert" class="text-bad">{{ data.problem }}</p>
      <FormField v-for="t in data.tills" :key="t.id" v-slot="f" :label="t.name">
        <select :id="f.id" class="input" :value="t.reader ?? ''" @change="choose(t.id, t.reader, $event.target as HTMLSelectElement)">
          <option value="">No reader</option>
          <option v-if="t.reader && !data.readers.some((r) => r.id === t.reader)" :value="t.reader">{{ t.readerName ?? t.reader }}</option>
          <option v-for="r in data.readers" :key="r.id" :value="r.id">{{ r.name }}{{ r.online ? '' : ' (not online)' }}</option>
        </select>
      </FormField>
      <p v-if="data.tills.some((t) => t.reader) && !data.methods.some((m) => m.onReader)" class="rounded-lg bg-warning/15 px-3 py-2">No way to pay uses the reader yet. Open <RouterLink to="/r/pos.method" class="link">Ways to pay</RouterLink>, choose the card, and switch on "Send the amount to the card reader of the till".</p>
      <p><RouterLink to="/r/pos.card_payment" class="link">Payments on the readers</RouterLink></p>
    </div>
  </section>
</template>
