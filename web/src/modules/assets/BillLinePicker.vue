<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import { formatDate, formatMoney } from '../../core/format'
import TextField from '../../core/ui/TextField.vue'
import type { BillLine } from './kit'

defineProps<{ problem?: string }>()
const emit = defineEmits<{ choose: [line: BillLine] }>()
const line = defineModel<BillLine | null>({ required: true })
const search = ref('')
const asked = ref('')
const { data: lines, error } = useQuery({ queryKey: computed(() => ['side', 'assets', 'bill-lines', asked.value]), queryFn: () => get<BillLine[]>(`/api/assets/bill-lines?search=${encodeURIComponent(asked.value)}`) })
let timer = 0
const typed = () => { clearTimeout(timer); timer = window.setTimeout(() => (asked.value = search.value), 250) }
function choose(l: BillLine) {
  line.value = l
  emit('choose', l)
}
</script>

<template>
  <div class="space-y-4">
    <TextField v-if="!line" v-model="search" label="Find the bill" placeholder="Bill number, supplier or what was bought" :error="problem" @input="typed" />
    <p v-if="error" role="alert" class="text-sm text-bad">{{ error.message }}</p>
    <div v-if="line" class="flex items-start justify-between gap-3 rounded-lg border border-line p-3 text-sm"><span class="min-w-0"><span class="block font-medium break-words">{{ line.description }}</span><span class="text-quiet">{{ line.bill }}, {{ line.supplier }}, {{ formatDate(line.date) }}, {{ formatMoney(line.left) }} left</span></span><button type="button" class="link shrink-0" @click="line = null">Change</button></div>
    <ul v-else-if="lines?.length" class="max-h-56 divide-y divide-line overflow-y-auto rounded-lg border border-line" aria-label="Lines of posted bills">
      <li v-for="l in lines" :key="l.id"><button type="button" class="flex w-full items-start justify-between gap-3 px-3 py-2.5 text-left text-sm hover:bg-raised" @click="choose(l)"><span class="min-w-0"><span class="block font-medium break-words">{{ l.description }}</span><span class="text-quiet">{{ l.bill }}, {{ l.supplier }}, {{ formatDate(l.date) }}</span></span><span class="shrink-0 tabular-nums">{{ formatMoney(l.left) }}</span></button></li>
    </ul>
    <p v-else-if="lines" class="text-sm text-quiet">No posted bill has something left for an asset. Post the bill first, or enter an opening value.</p>
  </div>
</template>
