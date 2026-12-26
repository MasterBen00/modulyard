<script setup lang="ts">
import { moved } from './blocks'

export interface Link { title: string; to: string }
const props = defineProps<{ title: string; field: string; fields: Record<string, string> }>()
const links = defineModel<Link[]>({ required: true })
const wrong = (i: number) => props.fields[`${props.field}.${i}`]
</script>

<template>
  <fieldset>
    <legend class="mb-1.5 text-sm font-medium">{{ title }}</legend>
    <div class="space-y-2">
      <div v-for="(l, i) in links" :key="i">
        <div class="flex items-center gap-1.5">
          <input v-model="l.title" class="input min-w-0 flex-1" :aria-label="`${title}, name of link ${i + 1}`" placeholder="Name" maxlength="60" /><input v-model="l.to" class="input min-w-0 flex-1" :aria-label="`${title}, address of link ${i + 1}`" placeholder="/about" :aria-invalid="!!wrong(i)" />
          <UButton color="neutral" variant="ghost" icon="i-lucide-arrow-up" size="sm" :disabled="!i" :aria-label="`Move link ${i + 1} up`" @click="links = moved(links, i, i - 1)" />
          <UButton color="neutral" variant="ghost" icon="i-lucide-trash-2" size="sm" :aria-label="`Remove link ${i + 1}`" @click="links = links.filter((_, k) => k !== i)" />
        </div>
        <p v-if="wrong(i)" class="mt-1 text-sm text-bad">{{ wrong(i) }}</p>
      </div>
    </div>
    <p v-if="fields[field]" class="mt-1 text-sm text-bad">{{ fields[field] }}</p>
    <UButton v-if="links.length < 20" class="mt-2" size="sm" color="neutral" variant="outline" icon="i-lucide-plus" @click="links = [...links, { title: '', to: '' }]">Add a link</UButton>
  </fieldset>
</template>
