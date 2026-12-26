<script setup lang="ts">
import { computed, ref } from 'vue'
import FormField from '../../core/ui/FormField.vue'
import { can } from '../../core/session'
import { typed } from './money'
import PinForm from './PinForm.vue'
import { online, openShift, phase, start } from './till'

const tills = computed(() => start.value!.tills)
const chosen = ref(tills.value.find((t) => !t.shift)?.id ?? tills.value[0]?.id ?? '')
const till = computed(() => tills.value.find((t) => t.id === chosen.value))
const opening = ref('')
const amount = computed(() => typed(opening.value || '0'))
const missing = computed(() => [!start.value!.booksReady && 'Accounting is not set up', !tills.value.length && 'there is no till', !start.value!.methods.length && 'there is no way to pay', !start.value!.cashiers.some((c) => c.ready) && 'no cashier has a PIN'].filter(Boolean) as string[])
</script>

<template>
  <div class="grid flex-1 place-items-center p-4">
    <div class="panel w-full max-w-md p-5 sm:p-6">
      <template v-if="phase === 'empty'">
        <h1 class="text-lg font-semibold">The till is not ready yet</h1>
        <p class="mt-2 text-sm text-quiet">Before you can sell: {{ missing.join(', ') }}.</p>
        <UButton v-if="can('pos.settings.manage')" class="mt-4" to="/pos/settings">Open till settings</UButton>
        <p v-else class="mt-2 text-sm text-quiet">Ask somebody who may change the till settings.</p>
      </template>
      <template v-else>
        <h1 class="mb-4 text-lg font-semibold">Open the till</h1>
        <p v-if="!online" role="alert" class="mb-4 text-sm text-bad">Opening a shift needs a connection.</p>
        <PinForm button="Open" :disabled="!online || !!till?.shift || amount === null" :work="(who, pin) => openShift(chosen, who, pin, amount!)">
          <template #default="{ fields }">
            <FormField v-slot="f" label="Till" :error="till?.shift ? 'This till is open on another device. Close it there, or let a manager close it under Shifts.' : undefined">
              <select :id="f.id" v-model="chosen" class="input min-h-11" :aria-describedby="f.describedby"><option v-for="t in tills" :key="t.id" :value="t.id">{{ t.name }}{{ t.branch ? `, ${t.branch}` : '' }}</option></select>
            </FormField>
            <FormField v-slot="f" label="Cash in the drawer now" :error="fields.opening ?? (amount === null ? 'Enter an amount, or 0.' : undefined)"><input :id="f.id" v-model="opening" inputmode="decimal" placeholder="0" class="input min-h-11 text-right tabular-nums" :aria-invalid="f.invalid" :aria-describedby="f.describedby" /></FormField>
          </template>
        </PinForm>
      </template>
    </div>
  </div>
</template>
