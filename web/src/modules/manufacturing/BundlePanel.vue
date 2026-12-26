<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post, remove } from '../../core/api'
import { formatNumber } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'

/** Bundles of an order and how far each of them is. */
const props = defineProps<{ order: string; unit: string; run: boolean }>()
interface One { id: string; code: string; quantity: string; pieces: string; next: string | null; steps: { work: string; name: string; good: string | null }[] }
const client = useQueryClient()
const url = computed(() => `/api/manufacturing/orders/${props.order}/bundles`)
const { data } = useQuery({ queryKey: computed(() => ['list', 'bundles', props.order]), queryFn: () => get<One[]>(url.value) })
const asking = ref(false)
const size = ref('20')
const form = useForm()
async function make() {
  let made = 0
  if (!(await form.submit(async () => { made = (await post<{ bundles: number }>(url.value, { size: size.value || null })).bundles }))) return
  toast(`${made} ${made === 1 ? 'bundle' : 'bundles'} made`)
  asking.value = false
  await client.invalidateQueries({ queryKey: ['list', 'bundles'] })
}
async function undo() {
  await attempt(() => remove(url.value), 'Bundles taken apart')
  await client.invalidateQueries({ queryKey: ['list', 'bundles'] })
}
const at = (b: One) => (b.next ? b.steps.find((s) => s.work === b.next)!.name : 'Done')
const untouched = computed(() => !!data.value?.length && data.value.every((b) => b.steps.every((s) => s.good === null)))
</script>

<template>
  <section v-if="data && (data.length || run)" class="panel p-4 text-sm" aria-label="Bundles">
    <h2 class="font-semibold">Bundles</h2>
    <p v-if="!data.length" class="mt-1 text-quiet">Keep pieces together with a ticket, and see who did what.</p>
    <ul v-else class="mt-2 max-h-72 divide-y divide-line overflow-y-auto" tabindex="0" aria-label="All bundles"><li v-for="b in data" :key="b.id" class="flex justify-between gap-3 py-1.5"><RouterLink :to="`/manufacturing/bundle/${encodeURIComponent(b.code)}`" class="link">{{ b.code }}</RouterLink><span class="text-right text-quiet">{{ formatNumber(b.pieces) }} {{ unit }}, {{ at(b) }}</span></li></ul>
    <div class="mt-3 flex flex-wrap gap-2">
      <UButton v-if="run" color="neutral" variant="outline" icon="i-lucide-boxes" @click="asking = true">Make bundles</UButton>
      <UButton v-if="data.length" color="neutral" variant="outline" icon="i-lucide-printer" :to="`/manufacturing/tickets/${order}`">Print tickets</UButton>
      <UButton v-if="run && untouched" color="neutral" variant="ghost" @click="undo">Take apart</UButton>
    </div>
    <ModalDialog v-if="asking" title="Make bundles" @close="asking = false">
      <form class="space-y-4" novalidate @submit.prevent="make">
        <TextField v-model="size" :label="`Pieces in one bundle, in ${unit}`" inputmode="decimal" :error="form.fields.value.size" help="The last one takes the rest." />
        <p v-if="form.problem.value && !form.fields.value.size" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Make them</UButton>
      </form>
    </ModalDialog>
  </section>
</template>
