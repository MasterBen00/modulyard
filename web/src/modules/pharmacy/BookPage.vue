<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { ref } from 'vue'
import { useRoute } from 'vue-router'
import { get, post } from '../../core/api'
import { formatMoment, formatNumber } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import PageHeader from '../../core/ui/PageHeader.vue'
import PageProblem from '../../core/ui/PageProblem.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { BOOK, typed, type BookLine } from './kit'

const id = useRoute().params.id as string
const client = useQueryClient()
const { data: b, error } = useQuery({ queryKey: ['pharmacy', 'book', id], queryFn: () => get<{ id: string; name: string; balance: string; canWrite: boolean; lines: BookLine[] }>(`/api/pharmacy/books/${id}`) })
const kind = ref<'' | 'IN' | 'COUNT' | 'DESTROYED'>('')
const quantity = ref('')
const text = ref('')
const witness = ref('')
const form = useForm()
const titles = { IN: 'Came in', COUNT: 'Count it', DESTROYED: 'Destroyed' }
const show = (k: 'IN' | 'COUNT' | 'DESTROYED') => { form.problem.value = ''; form.fields.value = {}; quantity.value = text.value = witness.value = ''; kind.value = k }
async function save() {
  if (!(await form.submit(() => post(`/api/pharmacy/books/${id}`, { kind: kind.value, quantity: typed(quantity.value), text: text.value, witness: witness.value })))) return
  toast('Written in the book')
  kind.value = ''
  await client.invalidateQueries({ queryKey: ['pharmacy'] })
}
</script>

<template>
  <PageProblem v-if="error && !b" :text="error.message" />
  <USkeleton v-else-if="!b" class="h-96 rounded-xl" aria-label="Loading" />
  <template v-else>
    <PageHeader :title="b.name" :note="`${formatNumber(b.balance)} in the book`" :back="{ to: '/pharmacy/book', title: 'Controlled medicines' }"><template v-if="b.canWrite"><UButton icon="i-lucide-list-checks" @click="show('COUNT')">Count it</UButton><UButton color="neutral" variant="outline" @click="show('IN')">Came in</UButton><UButton color="neutral" variant="outline" @click="show('DESTROYED')">Destroyed</UButton></template></PageHeader>
    <p v-if="!b.lines.length" class="panel max-w-2xl p-6 text-sm text-quiet">Nothing is written yet. Count what is in the safe to begin.</p>
    <ol v-else class="panel divide-y divide-line text-sm" aria-label="Lines of the book, newest first"><li v-for="l in b.lines" :key="l.id" class="grid grid-cols-[1fr_auto] gap-x-4 gap-y-0.5 px-4 py-3 sm:grid-cols-[10rem_1fr_6rem_6rem]"><span class="text-quiet max-sm:order-3">{{ formatMoment(l.at) }}</span>
      <span class="min-w-0 max-sm:order-1"><span class="font-medium">{{ BOOK[l.kind] }}</span><template v-if="l.fillNumber">, <RouterLink :to="`/pharmacy/bench/${l.fill}`" class="link">{{ l.fillNumber }}</RouterLink></template><span class="block text-quiet">{{ [l.text, l.person && `by ${l.person}`, l.witness && `with ${l.witness}`].filter(Boolean).join(', ') }}</span></span>
      <span class="text-right tabular-nums max-sm:order-2" :class="Number(l.change) < 0 && 'text-bad'">{{ Number(l.change) > 0 ? '+' : '' }}{{ formatNumber(l.change) }}</span><span class="text-right font-medium tabular-nums max-sm:order-4">{{ formatNumber(l.balance) }}<span class="sr-only"> left</span></span></li></ol>
    <ModalDialog v-if="kind" :title="titles[kind]" @close="kind = ''"><form class="space-y-4 text-sm" novalidate @submit.prevent="save"><TextField v-model="quantity" :label="kind === 'COUNT' ? 'How many are there?' : 'How many?'" inputmode="decimal" required :error="form.fields.value.quantity" />
      <TextField v-model="text" :label="kind === 'IN' ? 'From whom' : kind === 'COUNT' ? 'If it differs, why?' : 'Why and how'" maxlength="1000" :required="kind === 'DESTROYED'" :error="form.fields.value.text" /><TextField v-if="kind !== 'IN'" v-model="witness" label="Who was with you?" required maxlength="200" :error="form.fields.value.witness" />
      <p v-if="kind === 'IN'" class="text-quiet">A delivery that is received under Stock is written down by itself. Use this only without one.</p><p v-if="form.problem.value && !Object.keys(form.fields.value).length" role="alert" class="text-bad">{{ form.problem.value }}</p><div class="flex justify-end"><UButton type="submit" :loading="form.busy.value">Write it in the book</UButton></div></form></ModalDialog>
  </template>
</template>
