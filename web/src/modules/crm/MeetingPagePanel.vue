<script setup lang="ts">
import { computed } from 'vue'
import type { Rec, RecordType } from '../../core/records/types'
import CopyAddress from './CopyAddress.vue'

const props = defineProps<{ type: RecordType; record: Rec }>()
const address = computed(() => `${location.origin}/open/meet/${props.record.values.code}`)
</script>

<template>
  <section v-if="record.values.code" class="panel space-y-3 p-4 text-sm" aria-label="Address of this page">
    <h2 class="font-semibold">Address of this page</h2>
    <p v-if="record.archived">This page is archived, so its address does not work.</p>
    <template v-else>
      <p class="text-quiet">Put it in your emails or on your website. Free times leave out planned calls and meetings with a time, bookings, approved leave and holidays.</p>
      <CopyAddress :address label="Address of the page" />
      <UButton color="neutral" variant="outline" icon="i-lucide-external-link" external :to="address" target="_blank">Open the page</UButton>
    </template>
  </section>
</template>
