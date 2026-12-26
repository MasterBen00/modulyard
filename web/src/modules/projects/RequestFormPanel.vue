<script setup lang="ts">
import { computed } from 'vue'
import type { Rec, RecordType } from '../../core/records/types'
import { attempt } from '../../core/ui/toast'

const props = defineProps<{ type: RecordType; record: Rec }>()
const address = computed(() => `${location.origin}/open/ask/${props.record.values.code}`)
const copy = () => attempt(() => navigator.clipboard.writeText(address.value), 'Copied')
</script>

<template>
  <section v-if="!record.archived" class="panel space-y-3 p-4 text-sm" aria-label="Use this form">
    <h2 class="font-semibold">Use this form</h2>
    <p class="text-quiet">Everybody inside the company finds it under Ask for something. What they send becomes a task.</p>
    <UButton color="neutral" variant="outline" icon="i-lucide-clipboard-pen" :to="`/projects/ask/${record.id}`">Fill it in</UButton>
    <template v-if="record.values.open">
      <p class="text-quiet">People without a login use this address:</p>
      <div class="flex gap-2"><input class="input min-w-0" readonly :value="address" aria-label="Address of the form" @focus="($event.target as HTMLInputElement).select()" /><UButton color="neutral" variant="outline" icon="i-lucide-copy" @click="copy">Copy</UButton></div>
    </template>
  </section>
</template>
