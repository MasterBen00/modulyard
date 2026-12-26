<script setup lang="ts">
import { onBeforeUnmount, ref } from 'vue'
import { formatDate } from '../../core/format'
import FormField from '../../core/ui/FormField.vue'
import PhotoButton from '../../core/ui/PhotoButton.vue'
import TextField from '../../core/ui/TextField.vue'
import { shrink } from '../../core/ui/pictures'
import { toast } from '../../core/ui/toast'
import { causes, type Job, type Order, type Work } from './myWork'

/** One work order on the phone, from the start to the report. */
const props = defineProps<{ order: Order; items: { id: string; name: string }[]; today: string }>()
const emit = defineEmits<{ save: [title: string, job: Job]; done: [] }>()
const started = ref(props.order.state === 'STARTED')
const payer = ref('')
const checks = ref(props.order.checks.map((c) => ({ ...c })))
const parts = ref(props.order.parts.map((p) => ({ ...p })))
const hours = ref(Number(props.order.hoursToday) ? String(Number(props.order.hoursToday)) : '')
const result = ref(props.order.result ?? '')
const cause = ref(props.order.cause ?? '')
const problem = ref('')
const number = (text: string) => (/^\d+([.,]\d+)?$/.test(text.trim()) ? Number(text.trim().replace(',', '.')) : NaN)

const all = (step: Work['step']): Work => ({ step, at: new Date().toISOString(), checks: checks.value, parts: parts.value.filter((p) => number(p.quantity) > 0).map((p) => ({ ...p, quantity: String(number(p.quantity)) })), day: props.today, hours: !hours.value.trim() ? '0' : number(hours.value) <= 24 ? String(number(hours.value)) : null, result: result.value.trim() || null, cause: cause.value || null })
let timer = 0
let changed = false
function later() {
  changed = true
  clearTimeout(timer)
  timer = window.setTimeout(now, 1500)
}
function now() {
  clearTimeout(timer)
  if (!changed) return
  changed = false
  emit('save', `Work on ${props.order.title}`, { work: all('SAVE') })
}
onBeforeUnmount(now)
function start() {
  problem.value = props.order.askPayer && !payer.value ? 'Say who pays first.' : ''
  if (problem.value) return
  started.value = true
  emit('save', `Started ${props.order.title}`, { work: { step: 'START', at: new Date().toISOString(), payer: payer.value || null } })
}
function part(event: Event) {
  const box = event.target as HTMLSelectElement
  const item = props.items.find((i) => i.id === box.value)
  if (item && !parts.value.some((p) => p.itemId === item.id)) { parts.value.push({ itemId: item.id, name: item.name, quantity: '1' }); later() }
  box.value = ''
}
async function photos(files: File[]) {
  try { for (const file of files) emit('save', `Photo of ${props.order.title}`, { photo: await shrink(file) }); toast('Added') } catch { toast('This picture cannot be opened.', true) }
}
function finish() {
  const left = checks.value.filter((c) => c.needed && !c.done)
  problem.value = left.length ? `Do this first: ${left.map((c) => c.text).join(', ')}` : parts.value.some((p) => !(number(p.quantity) > 0)) ? 'Enter a quantity above 0 for each part.' : hours.value.trim() && !(number(hours.value) <= 24) ? 'Enter 0 to 24 hours.' : ''
  if (problem.value) return
  clearTimeout(timer)
  changed = false
  emit('save', `Finished ${props.order.title}`, { work: all('FINISH') })
  emit('done')
}
</script>

<template>
  <div class="panel space-y-1 p-4 text-sm"><p class="font-medium">{{ order.asset }}</p><p class="text-quiet">{{ [order.assetNumber, order.serial && `serial ${order.serial}`, order.place].filter(Boolean).join(', ') }}</p><p v-if="order.dueOn">Due on {{ formatDate(order.dueOn) }}</p><p v-if="order.instructions" class="border-t border-line pt-2 whitespace-pre-line">{{ order.instructions }}</p></div>
  <template v-if="!started">
    <p v-if="order.needsPermit" class="panel p-4 text-sm">This work needs an approved work permit. Without a connection this is checked later, so make sure you have it.</p>
    <fieldset v-if="order.askPayer" class="panel p-4 text-sm"><legend class="sr-only">Who pays</legend><p class="mb-2">Under warranty until {{ formatDate(order.askPayer) }}.</p><label class="flex min-h-10 items-center gap-3"><input v-model="payer" type="radio" value="CLAIM" class="size-5" />The supplier pays under warranty</label><label class="flex min-h-10 items-center gap-3"><input v-model="payer" type="radio" value="PAID" class="size-5" />We pay</label></fieldset>
    <p v-if="problem" role="alert" class="text-bad">{{ problem }}</p>
    <UButton size="xl" block class="min-h-13" icon="i-lucide-play" @click="start">Start</UButton>
  </template>
  <template v-else>
    <section v-if="checks.length" class="panel p-4" aria-label="Checks"><h2 class="mb-2 font-semibold">Checks</h2><ul class="divide-y divide-line"><li v-for="c in checks" :key="c.id" class="py-2.5"><label class="flex min-h-8 items-start gap-3"><input v-model="c.done" type="checkbox" class="mt-0.5 size-5" @change="later" /><span class="min-w-0 break-words">{{ c.text }}<span v-if="c.needed && !c.done" class="text-quiet"> (needed)</span></span></label><input v-model="c.note" class="input mt-1.5" :aria-label="`Note on ${c.text}`" placeholder="Note" maxlength="1000" @input="later" /></li></ul></section>
    <section class="panel space-y-3 p-4" aria-label="Parts used"><h2 class="font-semibold">Parts used</h2>
      <div v-for="(p, i) in parts" :key="p.itemId" class="flex items-center gap-2"><span class="min-w-0 flex-1 break-words">{{ p.name }}</span><input v-model="p.quantity" class="input w-20" inputmode="decimal" :aria-label="`Quantity of ${p.name}`" @input="later" /><UButton color="neutral" variant="ghost" icon="i-lucide-x" class="min-h-11" :aria-label="`Remove ${p.name}`" @click="parts.splice(i, 1); later()" /></div>
      <select v-if="items.length" class="input min-h-11" aria-label="Add a part" @change="part"><option value="">Add a part</option><option v-for="i in items" :key="i.id" :value="i.id">{{ i.name }}</option></select><p v-else class="text-sm text-quiet">Parts that were used before can be chosen here.</p>
    </section>
    <section class="panel space-y-4 p-4" aria-label="Report"><TextField v-model="hours" label="Your hours today" inputmode="decimal" class="max-w-40" @input="later" /><FormField v-if="order.kind === 'REPAIR'" v-slot="x" label="Why it broke"><select :id="x.id" v-model="cause" class="input min-h-11" @change="later"><option value="">Not known</option><option v-for="(title, key) in causes" :key="key" :value="key">{{ title }}</option></select></FormField><FormField v-slot="x" label="What was done"><textarea :id="x.id" v-model="result" class="input min-h-28" maxlength="10000" @input="later" /></FormField><PhotoButton label="Add a photo" @photos="photos" /></section>
    <p v-if="problem" role="alert" class="text-bad">{{ problem }}</p>
    <UButton size="xl" block class="min-h-13" icon="i-lucide-check" @click="finish">Finish</UButton>
  </template>
</template>
