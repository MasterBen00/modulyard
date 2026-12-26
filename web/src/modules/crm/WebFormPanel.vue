<script setup lang="ts">
import { computed } from 'vue'
import type { Rec, RecordType } from '../../core/records/types'
import CopyAddress from './CopyAddress.vue'

const props = defineProps<{ type: RecordType; record: Rec }>()
const address = computed(() => `${location.origin}/open/crm/form/${props.record.values.code}`)
</script>

<template>
  <section v-if="record.values.code" class="panel space-y-3 p-4 text-sm" aria-label="Address of this form">
    <h2 class="font-semibold">Address of this form</h2>
    <p v-if="record.archived">This form is archived, so its address does not work.</p>
    <template v-else>
      <p class="text-quiet">Link to it from your website, a message or a poster. Everyone who sends it becomes a lead.</p>
      <CopyAddress :address label="Address of the form" />
      <UButton color="neutral" variant="outline" icon="i-lucide-external-link" external :to="address" target="_blank">Open the form</UButton>
    </template>
  </section>
</template>
