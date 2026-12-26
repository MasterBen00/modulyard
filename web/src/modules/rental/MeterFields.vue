<script setup lang="ts">
import FormField from '../../core/ui/FormField.vue'
import TextField from '../../core/ui/TextField.vue'
import { TANK, type Meter, type Shown } from './kit'

/** What the meter and the tank of one unit show now. */
defineProps<{ meter: Meter; before?: boolean; hint?: boolean }>()
const shown = defineModel<Shown>({ required: true })
</script>

<template>
  <div class="grid gap-4 sm:grid-cols-2">
    <TextField v-if="meter.unit" v-model="shown.meter" :label="`Meter, ${meter.unit}`" required inputmode="numeric" maxlength="9" :help="before ? (meter.outMeter == null ? undefined : `It showed ${meter.outMeter} when it left`) : hint && meter.last != null ? `It showed ${meter.last} the last time` : undefined" />
    <FormField v-if="meter.fuel" v-slot="x" label="Tank" required :help="before && meter.outFuel != null ? `It left with: ${TANK[meter.outFuel]!.toLowerCase()}` : undefined"><select :id="x.id" v-model="shown.fuel" class="input" :aria-describedby="x.describedby"><option value="">Choose</option><option v-for="(t, i) in TANK" :key="t" :value="String(i)">{{ t }}</option></select></FormField>
  </div>
</template>
