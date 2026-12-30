<script setup lang="ts">
import { computed } from 'vue'
import { post, remove } from '../../core/api'
import { formatDate, formatMoment, formatMoney } from '../../core/format'
import { useForm } from '../../core/ui/form'
import LawForm from './LawForm.vue'
import UploadFile from './UploadFile.vue'
import { active, newKey, words, type MatterProps } from './office'

const props = defineProps<MatterProps>()
const form = useForm()
const receipts = computed(() => props.data.documents.filter((file) => file.kind === 'RECEIPT'))
let entryKey = newKey()
let expenseKey = newKey()
let timerKey = newKey()
async function timer(start: boolean) {
  if (await form.submit(() => start ? post(`${props.path}/timer`) : remove(`${props.path}/timer`))) await props.refresh()
}
</script>

<template>
  <div class="space-y-4">
    <h2 class="font-semibold">Time and expenses</h2>
    <div v-if="data.timer" class="space-y-3 rounded-md border border-line p-3">
      <p class="text-success">Timer started {{ formatMoment(data.timer.startedAt) }}</p>
      <LawForm label="Stop and save time" :fields="[{ key: 'name', label: 'Work done', required: true }]" :save="async (v) => { await post(path + '/timer/stop', { key: timerKey, name: words(v.name) }); timerKey = newKey(); await refresh() }" />
      <button type="button" class="link" :disabled="form.busy.value" @click="timer(false)">Discard timer</button>
    </div>
    <div v-else-if="active(record.values.state)"><UButton size="sm" icon="i-lucide-timer" :loading="form.busy.value" @click="timer(true)">Start timer</UButton></div>
    <p v-if="form.problem.value" class="text-bad" role="alert">{{ form.problem.value }}</p>
    <details v-if="active(record.values.state)" class="rounded-md border border-line p-3">
      <summary class="cursor-pointer font-medium">Add time by hand</summary>
      <LawForm class="mt-3" label="Save time" :initial="{ date: data.today }" :fields="[{ key: 'date', label: 'Work date', type: 'date', required: true }, { key: 'minutes', label: 'Minutes worked', type: 'number', required: true }, { key: 'name', label: 'Work done', required: true }]" :save="async (v) => { await post(path + '/work/TIME', { key: entryKey, date: words(v.date), minutes: words(v.minutes), name: words(v.name) }); entryKey = newKey(); await refresh() }" />
    </details>
    <details v-if="active(record.values.state)" class="rounded-md border border-line p-3">
      <summary class="cursor-pointer font-medium">Add an expense</summary>
      <UploadFile class="my-3" :path="path + '/files?receipt=true'" label="Upload receipt" @saved="refresh" />
      <LawForm label="Save expense" :initial="{ date: data.today }" :fields="[{ key: 'date', label: 'Expense date', type: 'date', required: true }, { key: 'name', label: 'What you paid for', required: true }, { key: 'amount', label: 'Amount', type: 'money', required: true }, { key: 'receiptId', label: 'Receipt', options: receipts, required: true }]" :save="async (v) => { await post(path + '/work/EXPENSE', { key: expenseKey, date: words(v.date), amount: words(v.amount), name: words(v.name), receiptId: words(v.receiptId) }); expenseKey = newKey(); await refresh() }" />
    </details>
    <p v-if="!data.work.length" class="text-quiet">No time or expenses yet.</p>
    <ul v-else class="divide-y divide-line"><li v-for="w in data.work" :key="w.id" class="space-y-1 py-2">
      <div class="flex flex-wrap justify-between gap-x-3"><b class="wrap-anywhere">{{ w.name }}</b><span>{{ formatMoney(w.amount, data.currency) }}</span></div>
      <p class="text-quiet wrap-anywhere">{{ formatDate(w.date) }} · {{ w.person }}<template v-if="w.kind === 'TIME'"> · {{ w.minutes }} min worked · {{ w.chargedMinutes }} min rounded</template><template v-if="w.billId"> · On a bill</template></p>
      <a v-if="w.receiptId" :href="`${path}/files/${w.receiptId}`" class="link">Download receipt</a>
    </li></ul>
  </div>
</template>
