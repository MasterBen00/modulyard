<script setup lang="ts">
import { computed, ref } from 'vue'
import { formatMoney, formatNumber } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { act, chooseMap, drive, mapApp } from './drive'
import FailDialog from './FailDialog.vue'
import FinishDialog from './FinishDialog.vue'
import { clock, count, kinds, mapApps, type MapApp } from './stops'
import type { DriveStop } from './types'

/** One stop with everything a driver needs at the door, in big buttons. */
const props = defineProps<{ stop: DriveStop; running: boolean; place: number }>()
const s = computed(() => props.stop.stop)
const dialog = ref<'done' | 'fail' | 'map' | ''>('')
const remember = ref(true)
const target = computed(() => (mapApp.value ? mapApps[mapApp.value].to(s.value) : ''))
const open = (app: MapApp) => {
  if (remember.value) void chooseMap(app)
  dialog.value = ''
}
const arrive = () => act(`Arrived: ${s.value.recipient}`, { kind: 'ARRIVE', stopId: s.value.id })
</script>

<template>
  <section class="panel overflow-hidden" :aria-label="`Stop ${place}: ${s.recipient}`">
    <div class="p-4">
      <p class="flex flex-wrap items-center gap-x-2 text-sm text-quiet"><span class="font-medium text-brand">Stop {{ place }}</span><span>around {{ clock(s.eta) }}</span><span v-if="s.window" class="font-medium text-ink">{{ s.window }}</span></p>
      <h2 class="mt-1 text-xl font-semibold break-words">{{ s.recipient }}</h2>
      <p class="mt-0.5 break-words whitespace-pre-line">{{ s.address }}</p>
      <p class="mt-2 text-sm text-quiet"><span v-if="s.kind !== 'DELIVER'" class="font-medium text-ink">{{ kinds[s.kind] }}: </span>{{ count(s.parcels, 'parcel') }}{{ s.weight ? `, ${formatNumber(s.weight)} kg` : '' }} · {{ s.number }}</p>
      <p v-if="Number(s.cashDue)" class="mt-3 flex items-center gap-2 rounded-lg bg-raised px-3 py-2 font-medium"><UIcon name="i-lucide-banknote" class="size-5 shrink-0" />Collect {{ drive?.currency }} {{ formatMoney(s.cashDue) }}</p>
      <p v-if="stop.instructions" class="mt-3 flex gap-2 text-sm"><UIcon name="i-lucide-message-square-text" class="mt-0.5 size-4 shrink-0 text-quiet" /><span class="break-words whitespace-pre-line">{{ stop.instructions }}</span></p>
      <details v-if="stop.goods" class="mt-2 text-sm"><summary class="min-h-11 content-center text-quiet">What is inside</summary><p class="whitespace-pre-line">{{ stop.goods }}</p></details>
    </div>
    <div class="grid grid-cols-2 gap-2 border-t border-line p-3">
      <UButton v-if="stop.phone" size="xl" color="neutral" variant="outline" icon="i-lucide-phone" class="min-h-12 justify-center" :to="`tel:${stop.phone.replace(/[^+0-9]/g, '')}`" :aria-label="`Call ${s.recipient}`">Call</UButton>
      <span v-else class="grid min-h-12 place-items-center text-sm text-quiet">No phone number</span>
      <UButton v-if="target" size="xl" color="neutral" variant="outline" icon="i-lucide-navigation" class="min-h-12 justify-center" :to="target" target="_blank" rel="noreferrer" :aria-label="`Navigate to ${s.recipient}`">Navigate</UButton>
      <UButton v-else size="xl" color="neutral" variant="outline" icon="i-lucide-navigation" class="min-h-12 justify-center" :aria-label="`Navigate to ${s.recipient}`" @click="dialog = 'map'">Navigate</UButton>
      <template v-if="running">
        <UButton v-if="s.state === 'OPEN'" size="xl" class="col-span-2 min-h-13 justify-center" icon="i-lucide-map-pin" @click="arrive">I am here</UButton>
        <template v-else><UButton size="xl" color="neutral" variant="outline" class="min-h-13 justify-center" icon="i-lucide-x" @click="dialog = 'fail'">Did not work</UButton><UButton size="xl" class="min-h-13 justify-center" icon="i-lucide-check" @click="dialog = 'done'">{{ s.kind === 'COLLECT' ? 'Collect' : 'Deliver' }}</UButton></template>
      </template>
    </div>
    <FinishDialog v-if="dialog === 'done'" :stop @close="dialog = ''" />
    <FailDialog v-if="dialog === 'fail'" :stop @close="dialog = ''" />
    <ModalDialog v-if="dialog === 'map'" title="Which map do you use?" @close="dialog = ''">
      <p class="mb-3 text-sm text-quiet">The address goes to the map you choose, only when you tap it.</p>
      <div class="grid gap-2"><UButton v-for="(app, key) in mapApps" :key="key" size="xl" color="neutral" variant="outline" class="min-h-12" :to="app.to(s)" target="_blank" rel="noreferrer" @click="open(key)">{{ app.title }}</UButton></div>
      <label class="mt-3 flex min-h-11 items-center gap-2.5 text-sm"><input v-model="remember" type="checkbox" />Always use this one</label>
    </ModalDialog>
  </section>
</template>
