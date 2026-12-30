<script setup lang="ts">
import { computed } from 'vue'
import { formatMoney, formatNumber } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import { me } from '../../core/session'
import CheckPrint from './CheckPrint.vue'
import { CHECKS, type Sheet } from './kit'
import { usePrint } from './print'
import { copy, useSide } from './side'

const props = defineProps<{ type: RecordType; record: Rec }>()
const { data: c } = useSide<Sheet>('garage.check_up', props.record.id, `/api/garage/checks/${props.record.id}`)
const { printing, print } = usePrint<boolean>()
const lines = computed(() => (c.value?.lines ?? []).map((l) => ({ ...l, value: l.value ? `${formatNumber(l.value)}${l.unit ? ` ${l.unit}` : ''}` : null, price: l.price ? formatMoney(l.price) : null })))
</script>

<template>
  <section v-if="c" class="panel space-y-3 p-4 text-sm" aria-label="Check"><h2 class="font-semibold">{{ CHECKS[c.state] }}</h2><p>{{ c.car }}, {{ c.contact }}</p><div class="flex flex-wrap gap-2"><UButton size="sm" :to="`/garage/check/${c.id}`">{{ c.state === 'OPEN' && c.canFloor ? 'Go on checking' : 'Open the check' }}</UButton><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-printer" @click="print(true)">Print</UButton></div><p v-if="c.page && c.state !== 'OPEN'"><button type="button" class="link" @click="copy(c.page)">Copy the link for the owner</button></p>
    <CheckPrint v-if="printing" :company="me?.company?.name ?? ''" :details="me?.company?.printDetails" :number="c.number" :car="c.car" :text="c.text" :lines="lines" /></section>
</template>
