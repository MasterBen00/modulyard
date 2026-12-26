<script setup lang="ts">
import { useQuery } from '@tanstack/vue-query'
import { computed, ref } from 'vue'
import { formatDate, formatNumber } from '../../core/format'
import ModalDialog from '../../core/ui/ModalDialog.vue'
import TextField from '../../core/ui/TextField.vue'
import { useForm } from '../../core/ui/form'
import { toast } from '../../core/ui/toast'
import { search } from './bill'
import * as money from './money'
import { ask, items, till } from './till'
import type { Item } from './types'

const props = defineProps<{ item?: Item }>()
defineEmits<{ close: [] }>()
interface Shop { id: string; name: string; here: boolean; free: string; incoming: string; nextOn: string | null }
const text = ref('')
const item = ref<Item | null>(props.item ?? null)
const found = computed(() => search(items.value.filter((i) => i.counted && !i.hasVariants), text.value, 12))
const { data, error } = useQuery({ queryKey: computed(() => ['pos', 'shops', item.value?.id]), queryFn: () => ask<Shop[]>('GET', `/api/pos/stock/${item.value!.id}/shops?till=${till.value!.id}`), enabled: computed(() => !!item.value), staleTime: 0 })
const from = ref<Shop | null>(null)
const quantity = ref('1')
const { busy, problem, fields, submit } = useForm()
async function send() {
  if (await submit(() => ask('POST', `/api/pos/stock/${item.value!.id}/ask`, { till: till.value!.id, from: from.value!.id, quantity: money.typed(quantity.value) }))) {
    toast(`${from.value!.name} sees it under Stock transfers.`)
    from.value = null
  }
}
</script>

<template>
  <ModalDialog :title="item ? item.name : 'Stock in other shops'" @close="$emit('close')">
    <template v-if="!item">
      <input v-model="text" type="search" class="input min-h-11" aria-label="Find an item" placeholder="Name or code of the item" autofocus />
      <ul class="mt-2 divide-y divide-line"><li v-for="i in found" :key="i.id"><button type="button" class="flex min-h-12 w-full items-center rounded-lg px-2 text-left text-sm font-medium hover:bg-raised" @click="item = i">{{ i.name }}</button></li>
        <li v-if="text.trim() && !found.length" class="py-6 text-center text-sm text-quiet">Nothing found.</li></ul>
    </template>
    <p v-else-if="error" role="alert" class="text-sm text-bad">{{ error.message }}</p>
    <ul v-else class="divide-y divide-line text-sm">
      <li v-for="s in data" :key="s.id" class="flex flex-wrap items-center gap-x-3 gap-y-1 py-2.5">
        <span class="min-w-0 flex-1"><span class="block font-medium break-words">{{ s.name }}{{ s.here ? ', here' : '' }}</span><span v-if="s.nextOn" class="block text-quiet">More on {{ formatDate(s.nextOn) }}</span></span>
        <span class="tabular-nums" :class="money.compare(s.free, 0) > 0 ? 'font-medium' : 'text-quiet'">{{ money.compare(s.free, 0) > 0 ? `${formatNumber(money.short(s.free))} free` : 'None' }}</span>
        <UButton v-if="!s.here && money.compare(s.free, 0) > 0" size="sm" color="neutral" variant="outline" :aria-label="`Ask ${s.name} for it`" @click="from = s">Ask for it</UButton>
        <form v-if="from?.id === s.id" class="flex w-full items-end gap-2 rounded-xl bg-raised p-3" novalidate @submit.prevent="send">
          <TextField v-model="quantity" class="flex-1" :label="`How many, in ${item.units[0]!.symbol}`" inputmode="decimal" autocomplete="off" :error="fields.quantity" /><UButton type="submit" size="lg" :loading="busy">Ask</UButton>
        </form>
        <p v-if="from?.id === s.id && problem && !fields.quantity" role="alert" class="w-full text-bad">{{ problem }}</p>
      </li>
      <li v-if="data && !data.length" class="py-6 text-center text-quiet">No stock is counted yet.</li>
    </ul>
    <UButton v-if="item && !props.item" class="mt-3" color="neutral" variant="ghost" icon="i-lucide-arrow-left" @click="item = null; from = null">Another item</UButton>
  </ModalDialog>
</template>
