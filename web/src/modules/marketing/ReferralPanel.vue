<script setup lang="ts">
import { computed } from 'vue'
import type { Rec, RecordType } from '../../core/records/types'
import CopyAddress from './CopyAddress.vue'

const props = defineProps<{ type: RecordType; record: Rec }>()
const address = computed(() => `${location.origin}/open/marketing/invite/${props.record.values.code}`)
</script>

<template>
  <section class="panel p-4 text-sm" aria-label="Invitation">
    <h2 class="mb-2 font-semibold">Address for friends</h2>
    <CopyAddress :address="address" label="Address of the invitation" />
    <p class="mt-2 text-quiet">Give this to the customer. A friend counts after they bought and paid.</p>
  </section>
</template>
