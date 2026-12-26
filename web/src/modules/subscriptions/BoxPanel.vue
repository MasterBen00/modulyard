<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get, post } from '../../core/api'
import { formatDate, formatNumber } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { attempt, toast } from '../../core/ui/toast'
import { API, useRefresh, type BoxView } from './shared'

/** The goods of a subscription: when the next box goes, and what went. */
const props = defineProps<{ id: string; version: number }>()
const refresh = useRefresh()
const url = computed(() => `${API}/${props.id}/boxes`)
const { data } = useQuery({ queryKey: computed(() => ['subscriptions', 'boxes', props.id, props.version]), queryFn: () => get<BoxView | null>(url.value) })
const states = { READY: 'Made ready', SENT: 'Sent', CANCELLED: 'Cancelled' }
const act = async (path: string, body: object, text: string) => { await attempt(() => post(path, body), text); await refresh() }
const moving = ref(false)
const to = ref('')
const form = useForm()
function ask() { to.value = data.value?.nextOn ?? ''; form.problem.value = ''; form.fields.value = {}; moving.value = true }
async function move() {
  if (!(await form.submit(() => post(`${url.value}/move`, { to: to.value || null })))) return
  toast('The next box has another day')
  moving.value = false
  await refresh()
}
</script>

<template>
  <section v-if="data" class="panel p-4 text-sm" aria-label="Boxes">
    <h2 class="font-semibold">Boxes</h2>
    <p v-if="!data.goods.length" class="mt-1 text-quiet">Nothing is in the box yet. Add goods to the plan or to this subscription.</p>
    <template v-else>
      <p class="mt-1">{{ data.nextOn ? `Next one on ${formatDate(data.nextOn)}` : 'The first one is planned the next morning after the start' }}, {{ data.rhythm }}.</p>
      <p v-if="data.waits" class="mt-1 text-warning">{{ data.waits }}</p>
      <ul class="mt-2 text-quiet"><li v-for="g in data.goods" :key="g.item" class="break-words">{{ formatNumber(g.quantity) }} {{ g.unit }} {{ g.name }}</li></ul>
      <p v-if="data.sendTo" class="mt-2 whitespace-pre-line break-words">To: {{ data.sendTo }}</p>
      <div v-if="data.canRun" class="mt-3 flex flex-wrap gap-2">
        <UButton v-if="data.nextOn && !data.waits" color="neutral" variant="outline" size="sm" @click="act(`${url}/skip`, { on: data.nextOn }, 'The next box is skipped')">Skip the next one</UButton>
        <UButton v-if="data.nextOn && !data.waits" color="neutral" variant="outline" size="sm" @click="ask">Another day</UButton>
        <UButton color="neutral" variant="ghost" size="sm" @click="act(`${url}/extra`, {}, 'A box is made ready')">Send one now</UButton>
      </div>
    </template>
    <ul v-if="data.boxes.length" class="mt-3 max-h-72 divide-y divide-line overflow-y-auto border-t border-line" tabindex="0" aria-label="Boxes until now">
      <li v-for="b in data.boxes" :key="b.id" class="py-2">
        <div class="flex justify-between gap-3"><RouterLink v-if="b.documentId" :to="`/r/${b.documentType}/${b.documentId}`" class="link">Box {{ b.number }}</RouterLink><span v-else>Box {{ b.number }}</span><span class="text-right text-quiet">{{ states[b.state] }}, {{ formatDate(b.sentOn ?? b.dueOn) }}</span></div>
        <UButton v-if="b.state === 'READY' && !b.documentId && data.canRun" class="mt-1" size="xs" color="neutral" variant="outline" @click="act(`${API}/boxes/${b.id}/sent`, {}, `Box ${b.number} is sent`)">It is sent</UButton>
      </li>
    </ul>
    <ModalDialog v-if="moving" title="Another day" @close="moving = false">
      <form class="space-y-4" novalidate @submit.prevent="move">
        <TextField v-model="to" label="Next box on" type="date" :min="data.earliest ?? undefined" :error="form.fields.value.to" help="The boxes after it move along." />
        <p v-if="form.problem.value && !form.fields.value.to" role="alert" class="text-bad">{{ form.problem.value }}</p>
        <UButton type="submit" :loading="form.busy.value">Save</UButton>
      </form>
    </ModalDialog>
  </section>
</template>
