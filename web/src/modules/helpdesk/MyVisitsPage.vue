<script setup lang="ts">
import { computed, ref } from 'vue'
import { formatDate, formatMoment } from '../../core/format'
import OfflinePage from '../../core/ui/OfflinePage.vue'
import { attempt } from '../../core/ui/toast'
import VisitWork from './VisitWork.vue'
import { dayOf, myVisits, states, type Visit } from './visits'

/** The visits of the person who holds this phone. It opens and works without a connection. */
const work = myVisits()
const picked = ref('')
const current = computed(() => work.shown.value?.visits.find((v: Visit) => v.id === picked.value))
function pick(id: string) { picked.value = id; scrollTo(0, 0) }
const day = (v: Visit) => (v.startsAt ? formatDate(dayOf(v.startsAt)) : 'No time yet')
const save = (visit: Visit, title: string, job: Parameters<typeof work.add>[2]) => attempt(() => work.add(title, visit.id, job))
</script>

<template>
  <OfflinePage :title="current ? current.title : 'My visits'" :note="current ? current.number : undefined" :work :back="!!current" @back="pick('')">
    <template #default="{ known }">
      <VisitWork v-if="current" :key="current.id" :visit="current" @save="(title, job) => save(current!, title, job)" @done="pick('')" />
      <template v-else>
        <div v-if="!known.visits.length" class="panel p-8 text-center"><UIcon name="i-lucide-map-pin-house" class="size-8 text-quiet" /><h2 class="mt-2 font-semibold">No visits for you</h2><p class="mt-1 text-sm text-quiet">New visits show up here.</p></div>
        <ul v-else class="space-y-3"><li v-for="(v, i) in known.visits" :key="v.id">
          <h2 v-if="i === 0 || day(v) !== day(known.visits[i - 1]!)" class="mb-2 font-semibold" :class="i > 0 && 'pt-2'">{{ day(v) }}</h2>
          <button type="button" class="panel w-full p-4 text-left" @click="pick(v.id)"><span class="flex items-start justify-between gap-3"><span class="min-w-0 font-medium break-words">{{ v.title }}</span><UBadge :color="v.state === 'PLANNED' ? 'neutral' : 'primary'" variant="subtle" class="shrink-0 rounded-full">{{ states[v.state] }}</UBadge></span><span v-if="v.startsAt" class="block text-sm">{{ formatMoment(v.startsAt) }}, {{ v.minutes }} minutes</span><span class="block text-sm text-quiet">{{ v.customer }}</span><span class="block text-sm whitespace-pre-line text-quiet">{{ v.address }}</span></button>
        </li></ul>
      </template>
    </template>
  </OfflinePage>
</template>
