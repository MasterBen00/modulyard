<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed } from 'vue'
import { get } from '../../core/api'
import { formatNumber } from '../../core/format'
import type { Rec } from '../../core/records/types'
import { can } from '../../core/session'
import { attempt } from '../../core/ui/toast'

/** What a label would say about this product. Shown as soon as one ingredient has facts. */
const props = defineProps<{ record: Rec }>()
interface Label { parts: { item: string; label: string; share: string; allergens: string[] }[]; allergens: string[]; hazards: string[]; missing: string[]; withoutNutrition: string[]; weight: boolean; nutrition: Record<string, string> | null }
const { data } = useQuery({ queryKey: computed(() => ['list', 'recipe-label', props.record.id, props.record.version]), queryFn: () => get<Label>(`/api/manufacturing/lists/${props.record.id}/label`) })
const rows = [['fat', 'Fat'], ['saturates', 'of which saturates'], ['carbohydrate', 'Carbohydrate'], ['sugars', 'of which sugars'], ['fibre', 'Fibre'], ['protein', 'Protein'], ['salt', 'Salt']] as const
const text = computed(() => `Ingredients: ${data.value?.parts.map((p) => p.label + (p.allergens.length ? ` (${p.allergens.join(', ').toUpperCase()})` : '')).join(', ')}.`)
const copy = () => attempt(() => navigator.clipboard.writeText(text.value), 'Copied')
</script>

<template>
  <section v-if="data?.parts.length" class="panel p-4 text-sm" aria-label="On the label">
    <div class="flex items-center justify-between gap-3"><h2 class="font-semibold">On the label</h2><UButton size="sm" color="neutral" variant="outline" icon="i-lucide-copy" @click="copy">Copy</UButton></div>
    <p v-if="data.missing.length" class="mt-2 break-words text-bad">Not complete. There are no facts for {{ data.missing.join(', ') }}. <RouterLink v-if="can('manufacturing.ingredient.create')" to="/r/manufacturing.ingredient/new" class="link">Add them</RouterLink></p>
    <ul class="mt-2 divide-y divide-line">
      <li v-for="p in data.parts" :key="p.item" class="flex justify-between gap-3 py-1.5"><span class="min-w-0 break-words">{{ p.label }}<strong v-if="p.allergens.length"> ({{ p.allergens.join(', ') }})</strong></span><span class="shrink-0 text-quiet tabular-nums">{{ formatNumber(p.share) }} %</span></li>
    </ul>
    <p v-if="data.allergens.length" class="mt-2 break-words">Contains <strong>{{ data.allergens.join(', ') }}</strong></p>
    <p v-if="data.hazards.length" class="mt-2 break-words text-quiet">Hazard codes of what goes in: {{ data.hazards.join(', ') }}. An expert decides the class of the mixture.</p>
    <table v-if="data.nutrition" class="mt-3 w-full border-t border-line">
      <caption class="py-1.5 text-left font-medium">In 100 g</caption>
      <tbody>
        <tr class="border-t border-line"><th scope="row" class="py-1 text-left font-normal">Energy</th><td class="text-right tabular-nums">{{ formatNumber(data.nutrition.kj) }} kJ / {{ formatNumber(data.nutrition.kcal) }} kcal</td></tr>
        <tr v-for="[key, title] in rows" :key="key" class="border-t border-line"><th scope="row" class="py-1 text-left font-normal" :class="title.startsWith('of') && 'pl-4 text-quiet'">{{ title }}</th><td class="text-right tabular-nums">{{ formatNumber(data.nutrition[key]) }} g</td></tr>
      </tbody>
    </table>
    <p v-else-if="!data.missing.length && data.withoutNutrition.length" class="mt-2 break-words text-quiet">For nutrition values, write down what is in 100 g of {{ data.withoutNutrition.join(', ') }}. Enter 0 where there is nothing.</p>
    <p v-else-if="!data.missing.length && !data.weight" class="mt-2 text-quiet">For nutrition values, write down the weight of the product itself under Ingredient facts.</p>
    <p class="mt-3 text-xs text-quiet">Worked out from the recipe. Whoever is responsible for the label has to check it.</p>
  </section>
</template>
