<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { get } from '../../core/api'
import { formatDate, formatMoment, today } from '../../core/format'
import type { Rec, RecordType } from '../../core/records/types'
import HandOverDialog from './HandOverDialog.vue'
import { conditions, happened, type Holding } from './kit'

const props = defineProps<{ type: RecordType; record: Rec }>()
const { data } = useQuery({ queryKey: computed(() => ['side', props.type.key, props.record.id, 'holding', props.record.version]), queryFn: () => get<Holding>(`/api/assets/${props.record.id}/holding`), placeholderData: (before) => before })
const dialog = ref<'' | 'give' | 'back'>('')
const all = ref(false)
const now = computed(() => data.value?.now)
const late = computed(() => !!now.value?.dueBackOn && now.value.dueBackOn < today())
const lines = computed(() => (all.value ? data.value?.history : data.value?.history.slice(0, 3)) ?? [])
</script>

<template>
  <section v-if="data" class="panel space-y-4 p-4 text-sm" aria-label="Who has it">
    <div>
      <h2 class="font-semibold">Who has it</h2>
      <p v-if="data.partOf" class="mt-1 text-quiet">Part of <RouterLink :to="`/r/assets.asset/${data.partOf.id}`" class="link">{{ data.partOf.name }}</RouterLink>, so it is wherever that is.</p>
      <template v-if="now">
        <p class="mt-2 text-base font-medium break-words">{{ now.holder ?? now.place ?? 'Nobody knows' }}</p>
        <p class="text-quiet"><template v-if="now.holder && now.place">{{ now.place }}, </template>since {{ formatDate(now.from) }}</p>
        <p v-if="now.dueBackOn" :class="late ? 'text-bad' : 'text-quiet'">{{ late ? 'Should have come back on' : 'Expected back on' }} {{ formatDate(now.dueBackOn) }}</p>
      </template>
      <p v-else class="mt-2 text-quiet">{{ record.values.state === 'DISPOSED' ? 'It was sold or disposed.' : 'Nobody has it.' }}</p>
      <p v-if="record.values.missingSince" class="mt-1 text-bad">Not found since {{ formatDate(record.values.missingSince as string) }}</p>
    </div>
    <div v-if="data.canGive" class="flex flex-wrap gap-2">
      <UButton icon="i-lucide-arrow-right-left" @click="dialog = 'give'">Hand over</UButton>
      <UButton v-if="now?.holder" color="neutral" variant="outline" icon="i-lucide-undo-2" @click="dialog = 'back'">Take back</UButton>
    </div>
    <div v-if="data.parts.length">
      <h3 class="font-medium">Parts</h3>
      <ul class="mt-1 space-y-1"><li v-for="p in data.parts" :key="p.id"><RouterLink :to="`/r/assets.asset/${p.id}`" class="link break-words">{{ p.name }}</RouterLink> <span class="text-quiet">{{ p.number }}</span></li></ul>
    </div>
    <div v-if="lines.length" class="border-t border-line pt-3">
      <h3 class="font-medium">Before</h3>
      <ol class="mt-2 space-y-2.5">
        <li v-for="h in lines" :key="h.id">
          <p class="break-words">{{ happened[h.kind] }}<template v-if="h.holder || h.place">: {{ [h.holder, h.place].filter(Boolean).join(', ') }}</template></p>
          <p class="text-quiet">{{ formatMoment(h.from) }}<template v-if="h.condition">, {{ conditions[h.condition]?.toLowerCase() }}</template><template v-if="h.signed">, <a :href="`/api/assets/assignments/${h.id}/signature`" target="_blank" class="link">signed by {{ h.signedBy }}</a></template></p>
          <p v-if="h.note" class="text-quiet break-words">{{ h.note }}</p>
        </li>
      </ol>
      <button v-if="data.history.length > 3" type="button" class="link mt-2" @click="all = !all">{{ all ? 'Show less' : `Show all ${data.history.length}` }}</button>
    </div>
    <HandOverDialog v-if="dialog" :asset="record.id" :name="(record.values.name as string)" :holding="data" :back="dialog === 'back'" @close="dialog = ''" />
  </section>
</template>
