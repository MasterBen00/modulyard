<script setup lang="ts">
import { computed, reactive, ref } from 'vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { split } from './bill'
import * as money from './money'
import { saveOrder } from './tables'
import { bill, held, saveBill } from './till'

const emit = defineEmits<{ close: [] }>()
const part = reactive<Record<string, string>>({})
const problem = ref('')
const guests = computed(() => [...new Set(bill.value.lines.map((l) => l.guest).filter((g) => g != null))].sort((a, b) => a! - b!))
function only(guest: number) { for (const l of bill.value.lines) part[l.id] = l.guest === guest ? money.short(l.quantity) : '' }
async function go() {
  const moved: Record<string, string> = {}
  for (const l of bill.value.lines) {
    const q = part[l.id]?.trim() ? money.typed(part[l.id]!) : '0'
    if (q === null || money.compare(q, 0) < 0 || money.compare(q, l.quantity) > 0 || (money.short(q).split('.')[1] ?? '').length > l.decimals) return (problem.value = `Of ${l.name}, choose up to ${money.short(l.quantity)}.`)
    moved[l.id] = q
  }
  if (Object.values(moved).every((q) => money.isZero(q))) return (problem.value = 'Choose what is paid now.')
  if (bill.value.order && !bill.value.order.part) {
    // The table has to know every line before some of them are paid.
    try { await saveOrder() } catch (error) { return (problem.value = (error as Error).message) }
  }
  const atTable = !!bill.value.order
  const now = split(bill.value, moved)
  // The rest is held, so it comes back with one press.
  if (bill.value.lines.length && !atTable) held.value.push({ ...bill.value, heldAt: new Date().toISOString(), name: 'Rest of a split bill' })
  bill.value = now
  await saveBill()
  emit('close')
}
</script>

<template>
  <ModalDialog title="Split the bill" @close="emit('close')">
    <form class="space-y-4" novalidate @submit.prevent="go">
      <p class="text-sm text-quiet">Choose what is paid now. The rest {{ bill.order ? 'stays at the table' : 'is held for the next payment' }}.</p>
      <div v-if="guests.length" class="flex flex-wrap gap-2"><UButton v-for="g in guests" :key="g!" color="neutral" variant="outline" size="sm" @click="only(g!)">Guest {{ g }}</UButton></div>
      <ul class="divide-y divide-line">
        <li v-for="l in bill.lines" :key="l.id" class="flex items-center gap-3 py-2 text-sm">
          <span class="min-w-0 flex-1">{{ l.name }}</span>
          <input v-model="part[l.id]" class="input min-h-11 w-20 text-right tabular-nums" inputmode="decimal" autocomplete="off" placeholder="0" :aria-label="`Paid now: ${l.name}`" />
          <button type="button" class="link w-14 text-left tabular-nums" @click="part[l.id] = money.short(l.quantity)">of {{ money.short(l.quantity) }}</button>
        </li>
      </ul>
      <p v-if="problem" role="alert" class="text-sm text-bad">{{ problem }}</p>
      <UButton type="submit" size="lg">Split</UButton>
    </form>
  </ModalDialog>
</template>
