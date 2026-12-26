<script setup lang="ts">
import { computed, ref } from 'vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { attempt } from '../../core/ui/toast'
import * as money from './money'
import PinForm from './PinForm.vue'
import { clearTable, leaveTable, loadRoom, moveTo, reopen, room, saveOrder, unsent } from './tables'
import { approve, bill, cashier } from './till'

const order = computed(() => bill.value.order!)
const fresh = computed(() => unsent(bill.value))
const courses = computed(() => [...new Set(fresh.value.map((l) => l.course).filter((c) => c != null))].sort((a, b) => a! - b!) as number[])
const busy = ref(false)
const dialog = ref<'guests' | 'move' | 'clear' | null>(null)
const guests = ref('')
async function run(work: () => Promise<unknown>, said?: string) {
  if (busy.value) return
  busy.value = true
  const ok = await attempt(work, said)
  busy.value = false
  if (ok) dialog.value = null
  return ok
}
const send = (course: number) => run(() => saveOrder(course), course ? `Course ${course} is with the kitchen` : 'The kitchen has it')
const leave = () => run(leaveTable)
async function count() {
  const n = Number(money.typed(guests.value) ?? 0)
  await run(async () => { const before = order.value.guests; order.value.guests = n; try { await saveOrder() } catch (error) { if (bill.value.order) bill.value.order.guests = before; throw error } })
}
const free = computed(() => room.value?.tables.filter((t) => !room.value!.orders.some((o) => o.tableId === t.id)) ?? [])
const gone = () => run(clearTable)
const needsManager = computed(() => !cashier.value?.manager && !bill.value.approvalId && bill.value.lines.some((l) => !money.isZero(l.sent ?? '0')))
const menu = computed(() => [[
  { label: 'Number of guests', icon: 'i-lucide-users', onSelect: () => { guests.value = String(order.value.guests); dialog.value = 'guests' } },
  { label: 'Move to another table', icon: 'i-lucide-move', onSelect: () => { void attempt(loadRoom); dialog.value = 'move' } },
  { label: 'Close without paying', icon: 'i-lucide-x', onSelect: () => { dialog.value = 'clear' } },
]])
</script>

<template>
  <div class="shrink-0 space-y-2 border-b border-line bg-brand/8 p-3 text-sm" role="group" aria-label="Table">
    <div class="flex items-center gap-2">
      <p class="min-w-0 flex-1 truncate font-semibold">{{ order.name }}<span class="font-normal text-quiet">, {{ order.part ? 'part of the bill' : `${order.guests} ${order.guests === 1 ? 'guest' : 'guests'}` }}</span></p>
      <UButton v-if="order.part" size="sm" color="neutral" variant="outline" icon="i-lucide-undo-2" :loading="busy" @click="run(() => reopen(order.id))">Whole bill</UButton>
      <template v-else><UDropdownMenu :items="menu"><UButton size="sm" color="neutral" variant="ghost" icon="i-lucide-ellipsis" aria-label="More for this table" /></UDropdownMenu><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-layout-grid" :loading="busy" @click="leave">Tables</UButton></template>
    </div>
    <div v-if="!order.part && fresh.length" class="flex flex-wrap gap-2">
      <UButton size="sm" icon="i-lucide-chef-hat" :loading="busy" @click="send(0)">Send to the kitchen</UButton>
      <template v-if="courses.length > 1 || (courses.length && fresh.some((l) => l.course == null))"><UButton v-for="c in courses" :key="c" size="sm" color="neutral" variant="outline" :disabled="busy" @click="send(c)">Only course {{ c }}</UButton></template>
    </div>
    <ModalDialog v-if="dialog === 'guests'" title="Number of guests" @close="dialog = null"><form class="space-y-4" novalidate @submit.prevent="count"><TextField v-model="guests" label="Guests" inputmode="numeric" autocomplete="off" autofocus /><UButton type="submit" :loading="busy">Save</UButton></form></ModalDialog>
    <ModalDialog v-if="dialog === 'move'" title="Move to another table" @close="dialog = null">
      <div class="grid grid-cols-3 gap-2"><UButton v-for="t in free" :key="t.id" size="lg" color="neutral" variant="outline" class="justify-center" :disabled="busy" @click="run(() => moveTo(t.id))">{{ t.name }}</UButton></div>
      <p v-if="!free.length" class="text-sm text-quiet">No table is free.</p>
    </ModalDialog>
    <ModalDialog v-if="dialog === 'clear'" title="Close without paying?" @close="dialog = null">
      <p class="mb-4 text-sm text-quiet">Everything that is not paid is taken off, and the kitchen is told to stop.</p>
      <PinForm v-if="needsManager" managers button="Approve" :work="approve" @done="gone" />
      <UButton v-else color="error" :loading="busy" @click="gone">Close it</UButton>
    </ModalDialog>
  </div>
</template>
