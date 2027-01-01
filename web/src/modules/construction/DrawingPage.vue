<script setup lang="ts">
import { useQuery, useQueryClient } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { get } from '../../core/api'
import { formatDate } from '../../core/format'
import { can } from '../../core/session'
import PageHeader from '../../core/ui/PageHeader.vue'
import PageProblem from '../../core/ui/PageProblem.vue'
import DefectDialog from './DefectDialog.vue'
import { WORDS, pinLook, spot, type Drawing } from './kit'

/** A drawing with its defects on it. Touch a place to write down a new one. */
const route = useRoute()
const router = useRouter()
const client = useQueryClient()
const id = computed(() => route.params.id as string)
const { data: d, error } = useQuery({ queryKey: computed(() => ['construction', 'drawing', id.value]), queryFn: () => get<Drawing>(`/api/construction/drawings/${id.value}`) })
const good = ref(false)
const large = ref(false)
const pins = computed(() => (d.value?.pins ?? []).filter((p) => good.value || p.state !== 'DONE'))
const at = ref<{ x: number; y: number } | null>(null)
const place = computed(() => can('construction.defect.create') && d.value?.state === 'CURRENT')
function touch(event: MouseEvent) { if (place.value) at.value = spot({ x: event.clientX, y: event.clientY }, (event.currentTarget as HTMLElement).getBoundingClientRect()) }
const picture = computed(() => (d.value?.file && d.value.kind?.startsWith('image/') ? `/api/files/${d.value.file}?preview=true` : null))
</script>

<template>
  <PageProblem v-if="error && !d" :text="error.message" />
  <USkeleton v-else-if="!d" class="h-96 rounded-xl" aria-label="Loading" />
  <template v-else>
    <PageHeader :title="`${d.code} ${d.name}`" :note="`Revision ${d.revision}`" :back="{ to: `/construction/site/${d.project}`, title: d.projectName }"><select v-if="d.revisions.length > 1" class="input w-auto" aria-label="Revision" :value="d.id" @change="router.push(`/construction/drawing/${($event.target as HTMLSelectElement).value}`)"><option v-for="r in d.revisions" :key="r.id" :value="r.id">Revision {{ r.revision }}, {{ formatDate(r.issuedOn) }}</option></select><UButton v-if="d.file" color="neutral" variant="outline" icon="i-lucide-external-link" :to="`/api/files/${d.file}?preview=true`" target="_blank" external>Open the file</UButton><UButton color="neutral" variant="ghost" icon="i-lucide-pencil" :to="`/r/construction.drawing/${d.id}`">Change</UButton></PageHeader>
    <p v-if="d.state === 'REPLACED'" class="mb-4 rounded-md bg-error/10 p-3 text-sm text-bad" role="alert">A newer drawing replaced this one. Do not build from it.</p>
    <div class="grid grid-cols-1 gap-5 text-sm xl:grid-cols-[1fr_20rem]">
      <section class="panel min-w-0 p-3" aria-label="Drawing">
        <template v-if="picture"><div class="mb-3 flex flex-wrap items-center justify-between gap-3"><p class="text-quiet">{{ place ? 'Touch the place where something is wrong.' : 'Defects are marked on it.' }}</p><button type="button" class="link" @click="large = !large">{{ large ? 'Fit it in' : 'Make it larger' }}</button></div>
          <div class="overflow-auto rounded-md border border-line bg-white" :class="large && 'max-h-[75dvh]'"><div class="relative" :class="[large ? 'w-[250%] sm:w-[180%]' : 'w-full', place && 'cursor-crosshair']" @click="touch"><img :src="picture" :alt="`${d.code} ${d.name}`" class="block w-full">
            <RouterLink v-for="(p, i) in pins" :key="p.id" :to="`/r/construction.defect/${p.id}`" class="absolute flex size-8 -translate-x-1/2 -translate-y-1/2 items-center justify-center rounded-full border-2 border-white text-xs font-semibold text-white shadow" :class="pinLook(p)" :style="{ left: `${Number(p.x) * 100}%`, top: `${Number(p.y) * 100}%` }" :aria-label="`${i + 1}: ${p.name}`" @click.stop>{{ i + 1 }}</RouterLink></div></div></template>
        <p v-else class="p-4 text-quiet">{{ d.file ? 'A PDF opens in its own window. To mark defects on a drawing, add it as a picture.' : 'This drawing has no file yet. Add it under Change.' }}</p>
      </section>
      <section class="panel p-5" aria-label="Defects on it"><h2 class="text-base font-semibold">Defects on it</h2><label class="mt-2 flex items-center gap-2 text-quiet"><input v-model="good" type="checkbox">Also those that are good again</label>
        <p v-if="!pins.length" class="mt-3 text-quiet">None.</p><ol v-else class="mt-3 divide-y divide-line"><li v-for="(p, i) in pins" :key="p.id"><RouterLink :to="`/r/construction.defect/${p.id}`" class="flex gap-3 py-2.5 hover:text-brand"><span class="flex size-6 shrink-0 items-center justify-center rounded-full text-xs font-semibold text-white" :class="pinLook(p)">{{ i + 1 }}</span><span><span class="font-medium">{{ p.name }}</span><span class="block text-quiet">{{ [p.place, WORDS[p.state], p.urgent && p.state === 'OPEN' ? 'urgent' : ''].filter(Boolean).join(', ') }}</span></span></RouterLink></li></ol></section>
    </div>
    <DefectDialog v-if="at" :project="d.project" :drawing="d.id" :at="at" @close="at = null" @done="at = null; client.invalidateQueries({ queryKey: ['construction'] })" />
  </template>
</template>
