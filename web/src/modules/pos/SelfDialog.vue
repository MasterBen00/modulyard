<script setup lang="ts">
import { computed, ref } from 'vue'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import { self, setSelf } from './self'
import { items, start } from './till'

const emit = defineEmits<{ close: [] }>()
const categories = computed(() => [...new Set(items.value.map((i) => i.category).filter((c) => c !== null))].sort((a, b) => a.localeCompare(b)))
const staff = ref([...self.value.staff])
const payable = computed(() => start.value!.methods.some((m) => ['CARD', 'WALLET', 'GIFT'].includes(m.kind)))
function begin() { emit('close'); setSelf({ on: true, staff: staff.value.filter((c) => categories.value.includes(c)) }) }
</script>

<template>
  <ModalDialog title="Self checkout" @close="emit('close')">
    <div class="space-y-4 text-sm">
      <p>Customers scan their things here and pay without cash. A member of staff confirms each payment at the card machine with a PIN. A gift card needs nobody.</p>
      <p>To get back to the till, touch “Staff” and type a PIN. That needs a connection.</p>
      <fieldset v-if="categories.length"><legend class="font-medium">Staff look first at</legend><p class="mb-2 text-quiet">For example things that are only for adults.</p>
        <div class="max-h-48 space-y-2 overflow-y-auto"><label v-for="c in categories" :key="c" class="flex cursor-pointer items-center gap-3"><input v-model="staff" type="checkbox" :value="c" />{{ c }}</label></div>
      </fieldset>
      <p v-if="!payable" role="alert" class="text-bad">This till has no way to pay without cash. Add one under Till settings.</p>
      <UButton size="lg" block :disabled="!payable" @click="begin">Start self checkout</UButton>
    </div>
  </ModalDialog>
</template>
