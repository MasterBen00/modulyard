<script setup lang="ts">
import { computed } from 'vue'
import { formatDate, formatMoment, formatMoney, formatNumber } from '../../core/format'
import type { Rec } from '../../core/records/types'
import { me } from '../../core/session'
import PaperPrint from './PaperPrint.vue'
import { fuel, type Agreement } from './kit'

const props = defineProps<{ record: Rec; about: Agreement }>()
const x = computed(() => props.record.values)
const text = (k: string) => (x.value[k] === null || x.value[k] === undefined ? '' : String(x.value[k]))
const lines = computed(() => {
  const a = props.about
  const unit = a.distanceUnit.toLowerCase()
  const all: [string, string][] = [['Car', `${a.car}, ${a.plate}`], ['Customer', props.record.labels.contactId ?? ''], ['Driver', text('driver')], ['Driving licence', [text('licence'), text('licenceUntil') && `until ${formatDate(text('licenceUntil'))}`].filter(Boolean).join(', ')], ['Went out', formatMoment(text('outAt'))], ['Comes back by', formatMoment(text('untilAt'))], ['Meter when it went', `${formatNumber(text('meterOut'))} ${unit}`], ['Fuel when it went', fuel(text('fuelOut'))], ['Damage when it went', text('damageOut') || 'None']]
  if (Number(a.dayPrice)) all.push(['Each day', formatMoney(a.dayPrice)])
  if (Number(a.distancePrice)) all.push([`Each ${unit}${a.freeDistance ? ` after ${formatNumber(a.freeDistance)} a day` : ''}`, formatMoney(a.distancePrice)])
  if (Number(a.fuelPrice)) all.push(['Each eighth of the tank that is missing', formatMoney(a.fuelPrice)])
  if (x.value.state === 'BACK') all.push(['Came back', formatMoment(text('backAt'))], ['Meter when it came back', `${formatNumber(text('meterIn'))} ${unit}`], ['Fuel when it came back', fuel(text('fuelIn'))], ['New damage', text('damageIn') || 'None'], ['Total', formatMoney(text('total') || 0)])
  return all.filter(([, value]) => value)
})
</script>

<template><PaperPrint :company="me?.company?.name ?? ''" :details="me?.company?.printDetails" title="Courtesy car" :under="text('number')"><table><tbody><tr v-for="[k, v] in lines" :key="k"><td>{{ k }}</td><td>{{ v }}</td></tr></tbody></table><template v-if="about.terms"><h2>What we agree on</h2><p class="text">{{ about.terms }}</p></template><div class="sign"><img v-if="x.signature" :src="`/api/files/${x.signature}?preview=true`" alt=""><p>{{ text('driver') }}, {{ formatMoment(text('outAt')) }}</p></div></PaperPrint></template>
