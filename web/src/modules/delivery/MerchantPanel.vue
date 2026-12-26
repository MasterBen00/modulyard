<script setup lang="ts">
import { computed, ref } from 'vue'
import { can, company } from '../../core/session'
import { newWith, type One } from '../../core/records/types'

const props = defineProps<{ record: One['record'] }>()
const day = ref(new Intl.DateTimeFormat('en-CA', { timeZone: company.value?.timeZone }).format(new Date()))
const labels = computed(() => ({ merchantId: String(props.record.values.name) }))
</script>

<template>
  <section class="panel space-y-4 p-5 text-sm">
    <h2 class="font-semibold">Parcels</h2>
    <p class="text-quiet">Give this contact access to the customer portal, and they add parcels there themselves, one by one or from a spreadsheet.</p>
    <div class="flex flex-wrap items-end gap-2">
      <div><label for="label-day" class="mb-1 block font-medium">Sent in on</label><input id="label-day" v-model="day" type="date" class="input w-auto" /></div>
      <UButton color="neutral" variant="outline" icon="i-lucide-printer" :to="`/delivery/labels?merchant=${record.id}&day=${day}`">Labels</UButton>
    </div>
    <div class="flex flex-wrap gap-2">
      <UButton v-if="can('delivery.job.create')" color="neutral" variant="outline" icon="i-lucide-plus" :to="newWith('delivery.job', { merchantId: record.id }, labels)">Add a parcel</UButton>
      <UButton v-if="can('delivery.payout.create')" color="neutral" variant="outline" icon="i-lucide-hand-coins" :to="newWith('delivery.payout', { merchantId: record.id }, labels)">Start a payout</UButton>
    </div>
  </section>
</template>
