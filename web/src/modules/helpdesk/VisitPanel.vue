<script setup lang="ts">
import type { Rec, RecordType } from '../../core/records/types'

/** What the customer signed. */
defineProps<{ type: RecordType; record: Rec }>()
</script>

<template>
  <section v-if="record.values.signer" class="panel p-4 text-sm" aria-label="Signature">
    <h2 class="mb-2 font-semibold">Signed by {{ record.values.signer }}</h2>
    <img :src="`/api/m/helpdesk/visits/${record.id}/signature`" :alt="`Signature of ${record.values.signer}`" class="w-full rounded-lg border border-line bg-white" />
  </section>
</template>
