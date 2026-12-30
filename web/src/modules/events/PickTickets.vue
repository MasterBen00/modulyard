<script setup lang="ts">
import { computed, ref } from 'vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import SeatPlan from './SeatPlan.vue'
import { many, type Area, type Kind, type Pick } from './kit'

/** How many of each kind, and which seats when somebody cares. Used by the box office and by the page for guests. */
const props = defineProps<{ kinds: (Kind & { was?: string | null; money: string; wasMoney?: string | null })[]; areas: Area[]; most: number }>()
const picks = defineModel<Pick[]>({ required: true })
const of = (kind: string) => picks.value.find((p) => p.kind === kind)
const all = computed(() => picks.value.reduce((n, p) => n + p.places, 0))
const limit = (k: Kind) => Math.min(k.left ?? Infinity, props.most - all.value + (of(k.id)?.places ?? 0))
function set(k: Kind, places: number) {
  const n = Math.max(0, Math.min(places, limit(k)))
  picks.value = props.kinds.flatMap((x) => { const p = of(x.id); const count = x.id === k.id ? n : p?.places ?? 0; return count ? [{ kind: x.id, places: count, seats: p && p.places === count ? p.seats : [] }] : [] })
}
const choosing = ref<Kind | null>(null)
const seats = ref<string[]>([])
const area = computed(() => props.areas.find((a) => a.name.toLowerCase() === choosing.value?.area?.toLowerCase()))
const others = computed(() => picks.value.filter((p) => p.kind !== choosing.value?.id && props.kinds.find((k) => k.id === p.kind)?.area?.toLowerCase() === choosing.value?.area?.toLowerCase()).flatMap((p) => p.seats))
function open(k: Kind) { seats.value = [...(of(k.id)?.seats ?? [])]; choosing.value = k }
function take() {
  picks.value = picks.value.map((p) => (p.kind === choosing.value!.id ? { ...p, seats: seats.value } : p))
  choosing.value = null
}
</script>

<template>
  <ul class="divide-y divide-line">
    <li v-for="k in kinds" :key="k.id" class="flex flex-wrap items-center gap-x-4 gap-y-2 py-3 first:pt-0 last:pb-0">
      <div class="min-w-0 flex-1 basis-48"><p class="font-medium break-words">{{ k.name }}</p><p v-if="k.about" class="text-quiet">{{ k.about }}</p><p v-if="k.left !== null && k.left > 0" class="text-quiet">{{ k.left }} left</p>
        <p v-if="k.seated && of(k.id)" class="mt-1">{{ of(k.id)!.seats.length ? (of(k.id)!.seats.length === 1 ? 'Seat ' : 'Seats ') + of(k.id)!.seats.join(', ') : 'The best free seats, side by side if we can.' }} <button type="button" class="link" @click="open(k)">{{ of(k.id)!.seats.length ? 'Change' : 'Choose seats' }}</button></p></div>
      <p class="tabular-nums"><s v-if="k.wasMoney" class="mr-1.5 text-quiet">{{ k.wasMoney }}</s>{{ k.money }}</p>
      <p v-if="k.closed || k.left === 0" class="ml-auto w-32 text-right text-quiet"><slot name="full" :kind="k">{{ k.closed ?? 'Sold out' }}</slot></p>
      <div v-else class="ml-auto flex w-32 items-center justify-end gap-1"><UButton color="neutral" variant="outline" class="size-10 justify-center" icon="i-lucide-minus" :disabled="!of(k.id)" :aria-label="`One ${k.name} less`" @click="set(k, (of(k.id)?.places ?? 0) - 1)" /><output class="w-8 text-center tabular-nums" :aria-label="`Number of ${k.name}`">{{ of(k.id)?.places ?? 0 }}</output><UButton color="neutral" variant="outline" class="size-10 justify-center" icon="i-lucide-plus" :disabled="(of(k.id)?.places ?? 0) >= limit(k)" :aria-label="`One ${k.name} more`" @click="set(k, (of(k.id)?.places ?? 0) + 1)" /></div>
    </li>
  </ul>
  <ModalDialog v-if="choosing && area" :title="`Choose ${many(of(choosing.id)?.places ?? 0, 'seat')} in ${area.name}`" wide @close="choosing = null">
    <SeatPlan v-model="seats" :area :most="of(choosing.id)?.places ?? 0" :blocked="others" />
    <div class="mt-4 flex flex-wrap items-center justify-between gap-3 text-sm"><p role="status">{{ seats.length ? seats.join(', ') : 'No seat chosen yet.' }}</p><UButton :disabled="seats.length !== of(choosing.id)?.places" @click="take">Take {{ seats.length === 1 ? 'this seat' : 'these seats' }}</UButton></div>
  </ModalDialog>
</template>
