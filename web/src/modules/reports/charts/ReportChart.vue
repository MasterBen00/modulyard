<script setup lang="ts">
import { computed, defineAsyncComponent } from 'vue'
import type { Look, Result } from '../reports'
import BarList from './BarList.vue'
import FlowChart from './FlowChart.vue'
import FunnelList from './FunnelList.vue'
import ShadeGrid from './ShadeGrid.vue'

/** The picture of a report. The table itself is shown by the page. */
const props = defineProps<{ result: Result; look: Look; most?: number }>()
const WorldMap = defineAsyncComponent(() => import('./WorldMap.vue'))
const chart = computed(() => ({ BAR: BarList, FUNNEL: FunnelList, FLOW: FlowChart, SHADES: ShadeGrid, MAP: WorldMap, LINE: null, TABLE: null })[props.look])
</script>

<template><component :is="chart" v-if="chart" :result :most /></template>
