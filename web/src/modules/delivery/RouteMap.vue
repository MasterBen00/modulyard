<script setup lang="ts">
import { computed, ref } from 'vue'
import { formatNumber } from '../../core/format'
import { clock, count, fit, hasPlace, type Dot } from './stops'
import type { Board, Place, Route, Stop, Waiting } from './types'

/** Our own drawing from coordinates. No map service is asked, so there are no streets on it. */
const props = defineProps<{ depot: Place; routes: Route[]; waiting?: Waiting[]; here?: Board['here'] }>()
const emit = defineEmits<{ job: [id: string] }>()

const WIDTH = 720, HEIGHT = 420
const colours = ['#2f7ae5', '#d9622b', '#199a6c', '#a45bd0', '#c98a00', '#d1487f', '#0f94a8', '#7a7f2a']
const only = ref('')
const lines = computed(() => props.routes.map((r, i) => ({ route: r, colour: colours[i % colours.length]!, stops: r.stops.filter(hasPlace) })).filter((l) => l.stops.length))
const shown = computed(() => lines.value.filter((l) => !only.value || l.route.id === only.value))
const loose = computed(() => (only.value ? [] : (props.waiting ?? []).filter(hasPlace)))
const depot = computed(() => (hasPlace(props.depot) ? (props.depot as Place & Dot) : null))
const dots = computed(() => [...(depot.value ? [depot.value] : []), ...shown.value.flatMap((l) => l.stops), ...loose.value])
const view = computed(() => fit(dots.value, WIDTH, HEIGHT))
const at = (d: Dot) => `translate(${view.value.x(d).toFixed(1)} ${view.value.y(d).toFixed(1)})`
const way = (stops: (Stop & Dot)[]) => [...(depot.value ? [depot.value] : []), ...stops, ...(depot.value ? [depot.value] : [])].map((d) => `${view.value.x(d).toFixed(1)},${view.value.y(d).toFixed(1)}`).join(' ')
const missing = computed(() => props.routes.flatMap((r) => r.stops).filter((s) => !hasPlace(s)).length + (props.waiting ?? []).filter((w) => !hasPlace(w)).length)
const place = (r: Route, s: Stop) => r.stops.indexOf(s) + 1
const says = (r: Route, s: Stop) => `${r.driverName}, stop ${place(r, s)}: ${s.recipient}, ${clock(s.eta)}`
</script>

<template>
  <section class="panel overflow-hidden" aria-label="Map">
    <p v-if="!dots.length" class="p-8 text-center text-sm text-quiet">Nothing has a place on the map yet. Type the coordinates of a job or an area, and of your depot in the settings.</p>
    <template v-else>
      <svg :viewBox="`0 0 ${WIDTH} ${HEIGHT}`" class="map block h-auto w-full" role="group" aria-label="Stops and routes">
        <defs><pattern id="delivery-grid" width="40" height="40" patternUnits="userSpaceOnUse"><path d="M40 0H0V40" fill="none" stroke="var(--ui-border)" stroke-width="1" /></pattern></defs>
        <rect :width="WIDTH" :height="HEIGHT" fill="url(#delivery-grid)" opacity="0.6" />
        <polyline v-for="l in shown" :key="l.route.id" :points="way(l.stops)" fill="none" :stroke="l.colour" stroke-width="2.5" stroke-linejoin="round" :stroke-dasharray="l.route.state === 'PLANNED' ? '7 5' : undefined" opacity="0.75" />
        <g v-for="w in loose" :key="w.id" :transform="at(w)" class="pin" tabindex="0" role="button" :aria-label="`To plan: ${w.recipient}`" @click="emit('job', w.id)" @keydown.enter="emit('job', w.id)">
          <title>To plan: {{ w.recipient }}, {{ w.address }}</title><circle r="16" fill="transparent" /><circle r="7" fill="var(--panel)" stroke="var(--ui-text-muted)" stroke-width="2.5" :stroke-dasharray="w.near ? '3 2' : undefined" />
        </g>
        <template v-for="l in shown" :key="l.route.id">
          <g v-for="s in l.stops" :key="s.id" :transform="at(s)" class="pin" tabindex="0" role="button" :aria-label="says(l.route, s)" @click="emit('job', s.job)" @keydown.enter="emit('job', s.job)">
            <title>{{ says(l.route, s) }}</title>
            <circle r="16" fill="transparent" /><circle r="11" :fill="s.state === 'DONE' ? 'var(--panel)' : s.state === 'FAILED' ? 'var(--ui-error)' : l.colour" :stroke="s.state === 'DONE' ? l.colour : 'var(--panel)'" stroke-width="2" :stroke-dasharray="s.near ? '3 2' : undefined" />
            <text text-anchor="middle" dy="4" font-size="11.5" font-weight="600" :fill="s.state === 'DONE' ? 'var(--ui-text-highlighted)' : '#fff'">{{ place(l.route, s) }}</text>
          </g>
        </template>
        <template v-for="h in here" :key="h.route">
          <g v-if="shown.some((l) => l.route.id === h.route)" :transform="at(h)"><title>Driver at {{ clock(h.at) }}</title><circle r="13" :fill="lines.find((l) => l.route.id === h.route)?.colour" opacity="0.25" /><circle r="5.5" :fill="lines.find((l) => l.route.id === h.route)?.colour" stroke="var(--panel)" stroke-width="2" /></g>
        </template>
        <g v-if="depot" :transform="at(depot)"><title>{{ depot.name }}</title><rect x="-9" y="-9" width="18" height="18" rx="4" fill="var(--ui-text-highlighted)" /><path d="M-5 5v-6l5-3.5 5 3.5v6z" fill="var(--panel)" /></g>
        <g :transform="`translate(16 ${HEIGHT - 16})`" stroke="var(--ui-text-muted)" stroke-width="1.5" fill="none"><path :d="`M0-5V0H${view.scale.width}V-5`" /><text x="4" y="-6" font-size="11" stroke="none" fill="var(--ui-text-muted)">{{ formatNumber(view.scale.km) }} km</text></g>
      </svg>
      <div class="flex flex-wrap items-center gap-x-1 gap-y-1 border-t border-line px-3 py-2 text-xs text-quiet">
        <button v-for="l in lines" :key="l.route.id" type="button" class="flex min-h-8 items-center gap-1.5 rounded-md px-2 hover:bg-raised" :class="only === l.route.id && 'bg-raised font-medium text-ink'" :aria-pressed="only === l.route.id" @click="only = only === l.route.id ? '' : l.route.id"><span class="size-2.5 rounded-full" :style="{ background: l.colour }" />{{ l.route.driverName }}</button>
        <span v-if="loose.length" class="flex items-center gap-1.5 px-2"><span class="size-2.5 rounded-full border-2 border-(--ui-text-muted)" />To plan</span>
        <span class="px-2">Straight lines, not roads.{{ missing ? ` ${count(missing, 'job has', 'jobs have')} no place on the map.` : '' }}</span>
      </div>
    </template>
  </section>
</template>

<style scoped>
.pin { cursor: pointer; outline: none; }
.pin:hover circle:nth-of-type(2), .pin:focus-visible circle:nth-of-type(2) { stroke: var(--ui-text-highlighted); stroke-width: 3; }
</style>
