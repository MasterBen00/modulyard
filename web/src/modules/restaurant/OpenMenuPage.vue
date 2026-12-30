<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute } from 'vue-router'
import { get } from '../../core/api'
import { formatDate, formatNumber } from '../../core/format'

/** The menu with its allergens. A guest ticks what they cannot eat, and those dishes step back. */
interface Dish { part: string | null; name: string; about: string | null; price: string | null; diet: string | null; halal: boolean; spicy: number | null; portion: string | null; calories: string | null; protein: string | null; carbs: string | null; fat: string | null; salt: string | null; allergens: { name: string; traces: boolean }[]; checkedOn: string | null }
const route = useRoute()
const { data, error } = useQuery({ queryKey: ['open-menu', route.params.company], queryFn: () => get<{ company: string; dishes: Dish[]; allergens: string[] }>(`/api/open/restaurant/${route.params.company as string}/menu`), retry: false })
const avoid = ref<string[]>([])
const diet = ref('')
const parts = computed(() => [...new Set(data.value?.dishes.map((d) => d.part ?? '') ?? [])])
const diets: Record<string, string> = { VEGAN: 'Vegan', VEGETARIAN: 'Vegetarian', FISH: 'With fish', MEAT: 'With meat' }
/** Nobody wrote down the allergens of a dish without a date, so it is never called safe. */
const why = (d: Dish) => (diet.value === 'VEGAN' && d.diet !== 'VEGAN' ? 'Not vegan' : diet.value === 'VEGETARIAN' && !['VEGAN', 'VEGETARIAN'].includes(d.diet ?? '') ? 'Not vegetarian'
  : diet.value === 'HALAL' && !d.halal ? 'Not halal' : avoid.value.length && !d.checkedOn ? 'Ask us, its allergens are not written down' : d.allergens.filter((a) => avoid.value.includes(a.name)).map((a) => (a.traces ? `Traces of ${a.name.toLowerCase()}` : a.name)).join(', '))
const facts = (d: Dish) => [[d.calories, 'kcal', 0], [d.protein, 'g protein', 1], [d.carbs, 'g carbohydrate', 1], [d.fat, 'g fat', 1], [d.salt, 'g salt', 2]].filter((f) => f[0] !== null).map((f) => `${formatNumber(f[0] as string, Number(f[0]) % 1 ? (f[2] as number) || 0 : 0)} ${f[1]}`).join(', ')
</script>

<template>
  <main class="mx-auto min-h-dvh w-full max-w-3xl space-y-6 px-4 py-8 sm:py-12">
    <div v-if="error" role="alert" class="panel p-6"><h1 class="text-lg font-semibold">This page is not open</h1><p class="mt-2 text-sm text-quiet">Check the address, or ask the restaurant.</p></div>
    <USkeleton v-else-if="!data" class="h-96 w-full rounded-xl" aria-label="Loading" />
    <template v-else>
      <header><p class="text-sm text-quiet">{{ data.company }}</p><h1 class="text-2xl font-semibold tracking-tight">Menu</h1></header>
      <section class="panel space-y-3 p-4 text-sm" aria-label="What you cannot eat">
        <fieldset v-if="data.allergens.length"><legend class="mb-2 font-medium">I cannot eat</legend><div class="flex flex-wrap gap-2"><label v-for="a in data.allergens" :key="a" class="cursor-pointer rounded-full border border-line px-3 py-1 has-checked:border-brand has-checked:bg-brand/10 has-focus-visible:ring-2 has-focus-visible:ring-brand"><input v-model="avoid" type="checkbox" :value="a" class="sr-only">{{ a }}</label></div></fieldset>
        <label class="flex items-center gap-2">I eat <select v-model="diet" class="input w-auto"><option value="">everything</option><option value="VEGETARIAN">vegetarian</option><option value="VEGAN">vegan</option><option value="HALAL">halal</option></select></label>
      </section>
      <section v-for="p in parts" :key="p" :aria-label="p || 'Dishes'">
        <h2 v-if="p" class="mb-2 text-lg font-semibold">{{ p }}</h2>
        <ul class="panel divide-y divide-line">
          <li v-for="d in data.dishes.filter((d) => (d.part ?? '') === p)" :key="d.name" class="p-4 text-sm" :class="why(d) && 'opacity-60'">
            <div class="flex justify-between gap-4"><h3 class="text-base font-medium">{{ d.name }}<span v-if="d.portion" class="text-sm font-normal text-quiet"> {{ d.portion }}</span></h3><p class="font-semibold whitespace-nowrap">{{ d.price }}</p></div>
            <p v-if="d.about" class="mt-0.5 break-words whitespace-pre-line text-quiet">{{ d.about }}</p>
            <p v-if="why(d)" class="mt-1 font-medium text-bad">{{ why(d) }}</p>
            <p class="mt-1 text-xs text-quiet">{{ [d.diet && diets[d.diet], d.halal && 'Halal', d.spicy && ['', 'A little spicy', 'Spicy', 'Very spicy'][d.spicy]].filter(Boolean).join(', ') }}</p>
            <p v-if="d.allergens.length" class="text-xs text-quiet">Contains {{ d.allergens.map((a) => (a.traces ? `traces of ${a.name.toLowerCase()}` : a.name.toLowerCase())).join(', ') }}</p>
            <p v-else-if="d.checkedOn" class="text-xs text-quiet">None of the 14 main allergens, checked on {{ formatDate(d.checkedOn) }}</p>
            <p v-if="facts(d)" class="text-xs text-quiet">{{ facts(d) }}</p>
          </li>
        </ul>
      </section>
      <p v-if="!data.dishes.length" class="text-sm text-quiet">There are no dishes here yet.</p>
      <p class="text-xs text-quiet">Tell us about an allergy when you order. We use all ingredients in one kitchen.</p>
    </template>
  </main>
</template>
