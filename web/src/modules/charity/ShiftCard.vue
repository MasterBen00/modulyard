<script setup lang="ts">
import { many, when, type Shift } from './kit'

defineProps<{ shift: Shift; zone: string }>()
</script>

<template>
  <li class="panel flex flex-col gap-3 p-4 sm:flex-row sm:items-center sm:justify-between"><div class="min-w-0"><h3 class="text-base font-semibold break-words">{{ shift.name }}</h3><p>{{ when(shift.startsAt, shift.endsAt, zone) }}</p><p v-if="shift.place" class="text-quiet">{{ shift.place }}</p><p v-if="shift.about" class="mt-1 max-w-prose whitespace-pre-line">{{ shift.about }}</p><p class="mt-1 text-quiet">{{ [shift.free ? `${many(shift.free, 'person', 'people')} still needed` : 'Enough people already', shift.skill ? `good for: ${shift.skill}` : '', shift.onlyChecked ? 'only with a background check' : ''].filter(Boolean).join(', ') }}</p></div><div class="shrink-0"><slot /></div></li>
</template>
