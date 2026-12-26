<script setup lang="ts">
import { ref } from 'vue'
import type { Rec, RecordType } from '../../core/records/types'
import { can } from '../../core/session'
import MoveDialog from './MoveDialog.vue'

defineProps<{ type: RecordType; record: Rec }>()
const moving = ref(false)
</script>

<template>
  <section v-if="!record.archived && can('subscriptions.prices.move')" class="panel space-y-3 p-4 text-sm" aria-label="Move customers">
    <h2 class="font-semibold">Move customers to this price</h2>
    <p class="text-quiet">Choose who gets it. You see the old and new amount for each of them before you confirm.</p>
    <UButton color="neutral" variant="outline" icon="i-lucide-users" @click="moving = true">Choose customers</UButton>
  </section>
  <MoveDialog v-if="moving" :record @close="moving = false" />
</template>
