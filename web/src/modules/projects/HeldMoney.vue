<script setup lang="ts">
import { computed, ref } from 'vue'
import { post } from '../../core/api'
import { formatDate, formatMoney } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'

/** What can be billed now, and what is held back until later. */
const props = defineProps<{ title: string; amount: number; held: { held: string; waiting: string }; who: string; until?: string | null; base: string; bill: string; button: string; may: boolean }>()
const emit = defineEmits<{ made: [id: string] }>()
const form = useForm()
const releasing = ref(false)
const sum = ref('')
const left = computed(() => Number(props.held.held) + Math.min(Number(props.held.waiting), 0))
async function make(path: string, body: object = {}) {
  let id = ''
  if (await form.submit(async () => { id = (await post<{ id: string }>(`${props.base}/${path}`, body)).id })) emit('made', id)
}
function start() {
  sum.value = String(left.value)
  releasing.value = true
}
</script>

<template>
  <section class="panel p-4 text-sm" :aria-label="title">
    <div class="flex flex-wrap items-center justify-between gap-2"><div><p class="text-quiet">{{ title }}</p><p class="mt-1 text-xl font-semibold tabular-nums">{{ formatMoney(amount) }}</p></div><UButton v-if="may" size="sm" :disabled="amount <= 0" :loading="form.busy.value && !releasing" @click="make(bill)">{{ button }}</UButton></div>
    <div v-if="Number(held.held) || Number(held.waiting)" class="mt-3 flex flex-wrap items-center justify-between gap-2 border-t border-line pt-3">
      <p>{{ who }} <span class="font-medium tabular-nums">{{ formatMoney(held.held) }}</span><template v-if="until">, until {{ formatDate(until) }}</template><span v-if="Number(held.waiting)" class="block text-quiet">{{ formatMoney(Math.abs(Number(held.waiting))) }} more {{ Number(held.waiting) > 0 ? 'in a draft' : 'is being billed in a draft' }}</span></p>
      <UButton v-if="may && left > 0" size="sm" color="neutral" variant="outline" @click="start">Bill it now</UButton>
    </div>
    <p v-if="form.problem.value && !releasing" role="alert" class="mt-2 text-bad">{{ form.problem.value }}</p>
    <ModalDialog v-if="releasing" title="Bill the money held back" @close="releasing = false">
      <form class="space-y-4" novalidate @submit.prevent="make('release-held', { amount: sum })">
        <TextField v-model="sum" label="Amount" inputmode="decimal" required :error="form.fields.value.amount" />
        <p v-if="form.problem.value && !form.fields.value.amount" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Make a draft</UButton>
      </form>
    </ModalDialog>
  </section>
</template>
