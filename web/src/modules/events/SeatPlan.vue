<script setup lang="ts">
import { computed } from 'vue'
import type { Area } from './kit'

/** The rows of one area with the stage at the top. Without `most`, it is only a picture. */
const props = defineProps<{ area: Area; most?: number; blocked?: string[] }>()
const chosen = defineModel<string[]>({ default: () => [] })
const taken = computed(() => new Set([...props.area.taken, ...(props.blocked ?? [])]))
const wheels = computed(() => new Set(props.area.wheelchair))
const wide = computed(() => props.area.rows[0]?.length ?? 0)
const rowName = (row: (string | null)[]) => { const seat = row.find(Boolean); return seat ? (seat.includes('-') ? seat.split('-')[0] : seat.replace(/\d+$/, '')) : '' }
const number = (seat: string) => seat.match(/\d+$/)?.[0]
function press(seat: string) {
  if (chosen.value.includes(seat)) chosen.value = chosen.value.filter((s) => s !== seat)
  // One more than wanted takes the place of the first.
  else chosen.value = [...chosen.value, seat].slice(-(props.most ?? 1))
}
const look = (seat: string) => chosen.value.includes(seat) ? 'bg-brand text-white dark:text-black border-brand' : taken.value.has(seat) ? 'bg-line border-line text-quiet' : 'border-quiet/60 hover:border-brand'
</script>

<template>
  <div>
    <div class="overflow-x-auto pb-2" tabindex="0" role="group" :aria-label="`Seats in ${area.name}`">
      <div class="mx-auto w-max">
        <p class="mb-3 rounded-b-xl border-b-2 border-quiet/40 pb-1 text-center text-xs text-quiet">Stage</p>
        <div v-for="(row, r) in area.rows" :key="r" class="mb-1 flex items-center gap-1"><span class="w-7 shrink-0 text-right text-xs text-quiet" aria-hidden="true">{{ rowName(row) }}</span>
          <template v-for="(seat, s) in row" :key="s"><span v-if="!seat" class="size-7" /><button v-else-if="most" type="button" class="grid size-7 place-items-center rounded-t-lg rounded-b border text-xs disabled:cursor-not-allowed" :class="look(seat)" :disabled="taken.has(seat) && !chosen.includes(seat)" :aria-pressed="chosen.includes(seat)" :aria-label="`Seat ${seat}${wheels.has(seat) ? ', for a wheelchair' : ''}${taken.has(seat) ? ', taken' : ''}`" @click="press(seat)"><UIcon v-if="wheels.has(seat)" name="i-lucide-accessibility" class="size-4" /><template v-else>{{ number(seat) }}</template></button>
            <span v-else class="grid size-7 place-items-center rounded-t-lg rounded-b border text-xs" :class="look(seat)"><UIcon v-if="wheels.has(seat)" name="i-lucide-accessibility" class="size-4" /><template v-else>{{ number(seat) }}</template></span></template>
          <span class="w-7 shrink-0" /></div>
      </div>
    </div>
    <p class="mt-2 flex flex-wrap items-center gap-x-4 gap-y-1 text-xs text-quiet"><span v-if="taken.size" class="flex items-center gap-1.5"><span class="size-4 rounded-t rounded-b-sm bg-line" />Taken</span><span v-if="wheels.size" class="flex items-center gap-1.5"><UIcon name="i-lucide-accessibility" class="size-4" />For a wheelchair</span><span v-if="wide > 8" class="sm:hidden">Move the plan sideways to see all seats.</span></p>
  </div>
</template>
