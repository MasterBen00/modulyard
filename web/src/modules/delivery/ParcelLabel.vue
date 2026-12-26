<script setup lang="ts">
import JsBarcode from 'jsbarcode'

export interface Label { code: string; recipient: string; phone: string | null; address: string; cash: string | null; hub: string | null; from: string; reference: string | null; number: number; of: number }
defineProps<{ label: Label }>()
const vBars = (el: SVGElement, b: { value: string }) => JsBarcode(el, b.value, { height: 45, fontSize: 15, margin: 0, width: 1.6 })
</script>

<template>
  <div class="parcel-label">
    <div class="flex justify-between gap-3 text-xs"><span>From {{ label.from }}</span><span>{{ label.number }} of {{ label.of }}</span></div>
    <p v-if="label.hub" class="my-1 text-2xl font-bold">{{ label.hub }}</p>
    <p class="text-base font-semibold">{{ label.recipient }}</p>
    <p class="text-sm whitespace-pre-line">{{ label.address }}</p>
    <p v-if="label.phone" class="text-sm">{{ label.phone }}</p>
    <p v-if="label.cash" class="mt-1 text-sm font-semibold">Collect {{ label.cash }}</p>
    <p v-if="label.reference" class="text-xs">Order {{ label.reference }}</p>
    <svg v-bars="label.code" class="mt-2 max-w-full" />
  </div>
</template>
