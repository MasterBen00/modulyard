<script setup lang="ts">
import JsBarcode from 'jsbarcode'
import { formatNumber } from '../../core/format'
import type { Pack, Packed } from './packages'

defineProps<{ delivery: Packed; pack: Pack; kind: string; at: number; of: number; contents: boolean }>()
const vBars = (svg: SVGElement, { value }: { value: string }) => JsBarcode(svg, value, { format: 'CODE128', width: 2, height: 56, margin: 0, fontSize: 14 })
</script>

<template>
  <article class="ship bg-white text-black">
    <p class="text-xs">From {{ delivery.from }}</p>
    <p class="mt-2 text-lg leading-tight font-bold">{{ delivery.contact }}</p>
    <p class="whitespace-pre-line">{{ delivery.to }}</p>
    <p class="mt-2 flex justify-between border-y border-black py-1 text-sm font-semibold"><span>{{ kind }} {{ at }} of {{ of }}</span><span>{{ pack.weight === null ? '' : `${formatNumber(pack.weight)} kg` }}</span></p>
    <p class="mt-1 text-xs">{{ [delivery.number === 'Draft' ? null : delivery.number, delivery.order, delivery.reference, pack.size].filter(Boolean).join(' · ') }}</p>
    <p v-if="contents && pack.contents.length" class="mt-1 text-xs">{{ pack.contents.map((c) => `${formatNumber(c.quantity)} ${c.unit} ${c.item}`).join(', ') }}</p>
    <svg v-bars="pack.number" class="mx-auto mt-2 max-w-full" />
  </article>
</template>
