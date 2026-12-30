<script setup lang="ts">
import PaperPrint from './PaperPrint.vue'
import { COLOURS, areas } from './kit'

/** The check on paper, for owners who like to hold it. */
interface Row { area: string | null; text: string; value: string | null; colour: string; note: string | null; price: string | null }
const props = defineProps<{ company: string; details?: string | null; number: string; car: string; text: string | null; lines: Row[] }>()
const groups = areas(props.lines.filter((l) => l.colour !== 'NONE'))
</script>

<template><PaperPrint :company="company" :details="details" title="Check of your car" :under="`${number}, ${car}`"><p v-if="text" class="text">{{ text }}</p><template v-for="g in groups" :key="g.name"><h2>{{ g.name }}</h2><table><tbody><tr v-for="(l, i) in g.lines" :key="i"><td>{{ l.text }}<template v-if="l.note"><br><small>{{ l.note }}</small></template></td><td>{{ l.value }}</td><td><b>{{ COLOURS[l.colour] }}</b></td><td>{{ l.price }}</td></tr></tbody></table></template></PaperPrint></template>
