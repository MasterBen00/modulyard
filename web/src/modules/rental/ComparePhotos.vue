<script setup lang="ts">
import { computed } from 'vue'
import { formatMoment } from '../../core/format'
import { sideBySide, type Handover, type Picture } from './kit'

/** Photos from before and after, next to each other. A person decides what they show; nothing is judged here. */
const props = defineProps<{ handovers: Handover[]; about?: string | null; after?: Picture[] }>()
const groups = computed(() => sideBySide(props.handovers, props.about, props.after))
</script>

<template>
  <div class="space-y-5 text-sm">
    <section v-for="g in groups" :key="g.about ?? ''" :aria-label="g.about ?? 'Everything'">
      <h3 class="mb-2 font-semibold">{{ g.about ?? 'Everything' }}</h3>
      <div class="grid grid-cols-2 gap-3">
        <div v-for="side in [{ title: 'Before', photos: g.before }, { title: 'After', photos: g.after }]" :key="side.title" class="min-w-0 space-y-2">
          <p class="text-quiet">{{ side.title }}</p>
          <p v-if="!side.photos.length" class="grid min-h-24 place-items-center rounded-lg border border-dashed border-edge p-3 text-center text-quiet">No photo</p>
          <figure v-for="(p, i) in side.photos" :key="p.id">
            <a :href="`/api/rental/pictures/${p.id}`" target="_blank" rel="noopener"><img :src="`/api/rental/pictures/${p.id}`" :alt="`${side.title}, photo ${i + 1}${g.about ? ` of ${g.about}` : ''}`" loading="lazy" class="max-h-96 w-full rounded-lg border border-edge bg-raised object-contain" /></a>
            <figcaption v-if="p.at" class="mt-1 text-quiet">{{ formatMoment(p.at) }}</figcaption>
          </figure>
        </div>
      </div>
    </section>
  </div>
</template>
